/*
 * Copyright 2024 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.agentservicesaccount.services

import javax.inject.Inject
import javax.inject.Singleton
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import org.apache.pekko.Done
import org.mongodb.scala.MongoException
import uk.gov.hmrc.agentservicesaccount.utils.RequestAwareLogging
import play.api.http.Status.CONFLICT
import play.api.http.Status.INTERNAL_SERVER_ERROR
import play.api.http.Status.TOO_MANY_REQUESTS
import play.api.mvc.RequestHeader
import uk.gov.hmrc.agentmtdidentifiers.model.Arn
import uk.gov.hmrc.agentmtdidentifiers.model.Utr
import uk.gov.hmrc.agentservicesaccount.config.AppConfig
import uk.gov.hmrc.agentservicesaccount.connectors.AgentEpayeRegistrationConnector
import uk.gov.hmrc.agentservicesaccount.connectors.AgentMappingConnector
import uk.gov.hmrc.agentservicesaccount.connectors.EnrolmentStoreProxyConnector
import uk.gov.hmrc.agentservicesaccount.connectors.HipConnector
import uk.gov.hmrc.agentservicesaccount.connectors.TaxEnrolmentsConnector
import uk.gov.hmrc.agentservicesaccount.models.CredId
import uk.gov.hmrc.agentservicesaccount.models.GroupId
import uk.gov.hmrc.agentservicesaccount.models.EspKnownFact
import uk.gov.hmrc.agentservicesaccount.models.subscription.*
import uk.gov.hmrc.agentservicesaccount.models.subscription.CallbackStatus.CallbackFailure
import uk.gov.hmrc.agentservicesaccount.models.subscription.CallbackStatus.CallbackSuccess
import uk.gov.hmrc.agentservicesaccount.models.subscription.AgentRegime.*
import uk.gov.hmrc.agentservicesaccount.models.subscription.SubscriptionStatus.NotSubscribed
import uk.gov.hmrc.agentservicesaccount.models.subscription.SubscriptionStatus.SubscriptionMapped
import uk.gov.hmrc.agentservicesaccount.models.subscription.SubscriptionStatus.SubscriptionOnAgency
import uk.gov.hmrc.agentservicesaccount.repositories.SubscriptionWorkItemRepository
import uk.gov.hmrc.agentservicesaccount.repositories.SubscriptionWorkItemRepository.FailureCallbackHandling.AlreadyPermanentlyFailed
import uk.gov.hmrc.agentservicesaccount.repositories.SubscriptionWorkItemRepository.FailureCallbackHandling.IgnoredAlreadySucceeded
import uk.gov.hmrc.agentservicesaccount.utils.RequestSupport
import uk.gov.hmrc.http.UpstreamErrorResponse
import uk.gov.hmrc.mongo.workitem.ProcessingStatus.PermanentlyFailed

@Singleton
class SubscriptionService @Inject() (
  agentEpayeRegistrationConnector: AgentEpayeRegistrationConnector,
  subscriptionWorkItemRepository: SubscriptionWorkItemRepository,
  enrolmentStoreProxyConnector: EnrolmentStoreProxyConnector,
  taxEnrolmentsConnector: TaxEnrolmentsConnector,
  agentMappingConnector: AgentMappingConnector,
  hipConnector: HipConnector,
  subscriptionAuditService: SubscriptionAuditService,
  subscriptionEmailService: SubscriptionEmailService,
  agentEntityTypeService: AgentEntityTypeService,
  appConfig: AppConfig
)(using ec: ExecutionContext)
extends RequestAwareLogging:

  private def maybeCaptureStubHeaders()(using request: RequestHeader): (Option[String], Option[String]) =
    if (appConfig.stubsCompatibilityMode)
      (RequestSupport.hc.sessionId.map(_.value), RequestSupport.hc.authorization.map(_.value))
    else
      (None, None)

  private def checkExistingEnrolments(
    regime: AgentRegime,
    groupId: GroupId
  )(using request: RequestHeader): Future[Done] = enrolmentStoreProxyConnector.queryEnrolmentsAllocatedToGroup(groupId).map { enrolments =>
    if enrolments.exists(e => e.service == regime.enrolmentKey && e.state == "Activated") then
      throw UpstreamErrorResponse(
        message = s"Already enrolled for ${regime.toString}",
        statusCode = CONFLICT,
        reportAs = CONFLICT
      )
    else Done
  }

  private def checkExistingWorkItem(
    arn: Arn,
    regime: AgentRegime
  ): Future[Done] = subscriptionWorkItemRepository.findByArnAndRegime(arn, regime).flatMap {
    case Some(existing) if existing.status != PermanentlyFailed =>
      Future.failed(UpstreamErrorResponse(
        message = s"${regime.toString} subscription already in progress",
        statusCode = CONFLICT,
        reportAs = CONFLICT
      ))
    case Some(existing) =>
      // Work items are uniquely keyed by (arn, regime). When a previous attempt is PermanentlyFailed we allow
      // the user to re-start, but must remove the existing document before inserting the new attempt.
      subscriptionWorkItemRepository.deletePermanentlyFailedById(existing.id).map {
        case true => Done
        case false =>
          // If the document wasn't deleted it has likely been updated concurrently; treat as "in progress".
          throw UpstreamErrorResponse(
            message = s"${regime.toString} subscription already in progress",
            statusCode = CONFLICT,
            reportAs = CONFLICT
          )
      }
    case None => Future.successful(Done)
  }

  def startSubscriptionProcess(
    arn: Arn,
    subscriptionRequest: SubscriptionRequest,
    regime: AgentRegime & AsyncSubscription,
    adminCredId: CredId,
    groupId: GroupId
  )(using request: RequestHeader): Future[Done] =
    for {
      _ <- checkExistingEnrolments(
        regime,
        groupId
      )
      _ <- checkExistingWorkItem(arn, regime)
      workItem <-
        subscriptionRequest match {
          case request: PayeSubscriptionRequest =>
            createPayeWorkItem(
              arn,
              request,
              adminCredId,
              groupId
            )
          case request: (SaSubscriptionRequest | CtSubscriptionRequest) =>
            createWorkItem(
              arn,
              request,
              regime,
              adminCredId,
              groupId
            )
          case _ => Future.failed(UpstreamErrorResponse(s"$regime subscriptions cannot be processed asynchronously", INTERNAL_SERVER_ERROR))
        }
      result <- subscriptionWorkItemRepository
        .pushNew(workItem)
        .map(_ => Done)
        .recoverWith {
          case e: MongoException if e.getMessage.contains("E11000") =>
            // `findByArnAndRegime` is not enough under concurrency: two requests can race and the loser will hit the unique
            // (arn, regime) index. Return the intended conflict response in that case.
            Future.failed(UpstreamErrorResponse(
              s"${regime.toString} subscription already in progress",
              TOO_MANY_REQUESTS,
              TOO_MANY_REQUESTS
            ))
        }
    } yield result

  private def createPayeWorkItem(
    arn: Arn,
    subscriptionRequest: PayeSubscriptionRequest,
    adminCredId: CredId,
    groupId: GroupId
  )(using request: RequestHeader): Future[SubscriptionWorkItem] =
    // PAYE allows us to create an agent reference and trigger known fact setup up front, so we can create the work item that skips the callback process
    agentEpayeRegistrationConnector.register(subscriptionRequest).map { agentReference =>
      // Local stub-only: ESP stubs require session + bearer; never persist in QA/Prod.
      val (optSessionId, optBearerToken) = maybeCaptureStubHeaders()

      SubscriptionWorkItem(
        arn = arn,
        subscriptionRequest = subscriptionRequest,
        regime = PAYE,
        agentReference = Some(agentReference),
        groupId = groupId,
        adminCredId = adminCredId,
        sessionId = optSessionId,
        bearerToken = optBearerToken
      )
    }

  private def createWorkItem(
    arn: Arn,
    subscriptionRequest: SaSubscriptionRequest | CtSubscriptionRequest,
    regime: AgentRegime,
    adminCredId: CredId,
    groupId: GroupId
  )(using request: RequestHeader): Future[SubscriptionWorkItem] =
    // Local stub-only: ESP stubs require session + bearer; never persist in QA/Prod.
    val (optSessionId, optBearerToken) = maybeCaptureStubHeaders()

    agentEntityTypeService.resolve(arn).map { entityType =>
      SubscriptionWorkItem(
        arn = arn,
        subscriptionRequest = subscriptionRequest,
        regime = regime,
        agentReference = None,
        groupId = groupId,
        adminCredId = adminCredId,
        sessionId = optSessionId,
        bearerToken = optBearerToken,
        entityType = entityType
      )
    }

  def handleRoboticsCallback(
    callback: SubscriptionCallback
  )(using RequestHeader): Future[SubscriptionService.CallbackHandling] =
    callback.status match {
      case CallbackSuccess =>
        // Callback success does not mean subscription is complete; it unblocks the next workflow stage.
        // We set the agentReference and return the work item to ToDo so the post-callback worker (APB-10570)
        // can pick it up.
        subscriptionWorkItemRepository.addAgentReference(
          callback.agentId.getOrElse(throw new RuntimeException("missing agentId after validating model")),
          callback.requestId,
          appConfig.knownFactsAvailableAt(callback.targetSystem)
        ).map {
          case true => SubscriptionService.CallbackHandling.Handled
          case false => SubscriptionService.CallbackHandling.NotFound
        }
      case CallbackFailure =>
        subscriptionWorkItemRepository.handleFailureCallback(callback.requestId).flatMap {
          case SubscriptionWorkItemRepository.FailureCallbackHandling.MarkedPermanentlyFailed(workItem) =>
            logger.warn(s"[handleRoboticsCallback] Robotics failed to process request for ${callback.requestId}, work item marked as permanently failed")
            for {
              _ <- subscriptionAuditService.auditFailure(
                arn = workItem.item.arn,
                regime = workItem.item.regime,
                failureReason = s"Robotics callback failure: ${callback.requestMessage}"
              )
              _ <- subscriptionEmailService.sendFailureEmailIgnoreErrors(workItem.item)
            } yield SubscriptionService.CallbackHandling.Handled
          case AlreadyPermanentlyFailed | IgnoredAlreadySucceeded => Future.successful(SubscriptionService.CallbackHandling.Handled)
          case SubscriptionWorkItemRepository.FailureCallbackHandling.NotFound => Future.successful(SubscriptionService.CallbackHandling.NotFound)
        }
    }

  // Check priority as follows:
  // 1 - Return status of an in progress work item if the regime supports async subscription
  // 2 - Return whether the groupId owns the enrolment already
  // 3 - Return whether there is a mapping present if the regime supports mapping
  // 4 - Return that there is a failed subscription if the regime supports async subscription and the work item is permanently failed
  // 5 - Return not subscribed
  def getSubscriptionInfo(
    arn: Arn,
    groupId: GroupId,
    regimes: Seq[AgentRegime]
  )(using requestHeader: RequestHeader): Future[Seq[SubscriptionInfo]] = Future.sequence(regimes.map { regime =>
    for {
      optWorkItem <- // Any work item for a regime that supports async subscription will be returned here
        if regime.isInstanceOf[AsyncSubscription] then
          subscriptionWorkItemRepository.findByArnAndRegime(arn, regime)
        else Future.successful(None)
      workItemInProgress = optWorkItem.exists(_.status != PermanentlyFailed)
      groupIdOwnsEnrolment <- // Only checked if prior check returned nothing
        if !workItemInProgress then
          enrolmentStoreProxyConnector.queryEnrolmentsAllocatedToGroup(groupId).map(_.exists(e => e.service == regime.enrolmentKey && e.state == "Activated"))
        else Future.successful(false)
      mappingExistsIfSupported <- // Only checked if prior check returned nothing
        if !workItemInProgress && !groupIdOwnsEnrolment && regime.isInstanceOf[HasMapping] then
          agentMappingConnector.getMappings(arn, regime).map(_.nonEmpty)
        else Future.successful(false)
    } yield optWorkItem match {
      case Some(workItem) if workItemInProgress =>
        SubscriptionInfo(
          regime = regime,
          subscriptionStatus = SubscriptionStatus.fromProcessingStatus(workItem.status),
          creationDate = Some(workItem.receivedAt)
        )
      case _ if groupIdOwnsEnrolment =>
        SubscriptionInfo(
          regime = regime,
          subscriptionStatus = SubscriptionOnAgency
        )
      case _ if mappingExistsIfSupported =>
        SubscriptionInfo(
          regime = regime,
          subscriptionStatus = SubscriptionMapped
        )
      case _ =>
        SubscriptionInfo(
          regime = regime,
          subscriptionStatus = optWorkItem.fold[SubscriptionStatus](NotSubscribed)(workItem => SubscriptionStatus.fromProcessingStatus(workItem.status)),
          creationDate = optWorkItem.map(_.receivedAt)
        )
    }
  })

  def subscribeSynchronously(
    arn: Arn,
    subscriptionRequest: SubscriptionRequest,
    regime: AgentRegime & SyncSubscription,
    adminCredId: CredId,
    groupId: GroupId
  )(using request: RequestHeader): Future[AgentReference] =
    for {
      // TODO No recovery mechanism for when the subscription fails exists yet, would need to be added per regime. e.g. for STT we would need to recover the sttId and resubscribe on EACD.
      _ <- checkExistingEnrolments(
        regime,
        groupId
      )
      utr <- getUtrForArn(arn)
      safeId <- getSafeIdForUtr(utr)
      agentReference <- subscribeToRegime(
        safeId,
        regime,
        subscriptionRequest
      )
      _ <- createKnownFacts(
        arn,
        regime,
        agentReference
      )
      _ <- taxEnrolmentsConnector.allocateAgentEnrolment(
        arn,
        regime,
        groupId,
        agentReference,
        adminCredId
      )
    } yield agentReference

  private def getUtrForArn(
    arn: Arn
  )(using request: RequestHeader): Future[Utr] = hipConnector.getAgentRecord(arn)
    .map(_.uniqueTaxReference.getOrElse(throw UpstreamErrorResponse(
      s"$arn does not have a UTR in the Agent Record, subscription cannot proceed",
      INTERNAL_SERVER_ERROR
    )))

  private def getSafeIdForUtr(
    utr: Utr
  )(using request: RequestHeader): Future[String] = hipConnector.getRegistration(utr)
    .map(_.map(_.safeId).getOrElse(throw UpstreamErrorResponse(
      s"UTR ${utr.value} does not have a SafeId in the Agent Record, subscription cannot proceed",
      INTERNAL_SERVER_ERROR
    )))

  private def subscribeToRegime(
    safeId: String,
    regime: AgentRegime & SyncSubscription,
    subscriptionRequest: SubscriptionRequest
  )(using request: RequestHeader): Future[AgentReference] =
    (regime, subscriptionRequest) match
      case (STT, sttRequest: SttSubscriptionRequest) => hipConnector.subscribeToStt(safeId = safeId, subscriptionRequest = sttRequest)
      case _ => throw UpstreamErrorResponse(s"Unsupported regime $regime for synchronous subscription", INTERNAL_SERVER_ERROR)

  private def createKnownFacts(
    arn: Arn,
    regime: AgentRegime,
    agentReference: AgentReference
  )(using request: RequestHeader): Future[Done] =
    regime match
      case STT =>
        taxEnrolmentsConnector.createKnownFacts(
          regime,
          agentReference,
          Seq(EspKnownFact("AgentReferenceNumber", arn.value))
        )
      case _ => throw UpstreamErrorResponse(s"Unhandled regime $regime for known facts setup", INTERNAL_SERVER_ERROR)

object SubscriptionService:
  enum CallbackHandling:

    case Handled
    case NotFound
