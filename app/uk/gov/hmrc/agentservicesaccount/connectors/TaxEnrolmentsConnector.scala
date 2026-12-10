/*
 * Copyright 2026 HM Revenue & Customs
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

package uk.gov.hmrc.agentservicesaccount.connectors

import org.apache.pekko.Done
import play.api.http.Status.*
import play.api.libs.json.Json
import play.api.libs.json.Reads
import play.api.libs.ws.JsonBodyWritables.writeableOf_JsValue
import play.api.mvc.RequestHeader
import uk.gov.hmrc.agentmtdidentifiers.model.Arn
import uk.gov.hmrc.agentservicesaccount.config.AppConfig
import uk.gov.hmrc.agentservicesaccount.models.*
import uk.gov.hmrc.agentservicesaccount.models.subscription.AgentReference
import uk.gov.hmrc.agentservicesaccount.models.subscription.AgentRegime
import uk.gov.hmrc.agentservicesaccount.models.subscription.PayePostcode
import uk.gov.hmrc.agentservicesaccount.utils.RequestSupport.hc
import uk.gov.hmrc.http.HttpReads.Implicits.*
import uk.gov.hmrc.http.HeaderCarrier
import uk.gov.hmrc.http.HttpResponse
import uk.gov.hmrc.http.StringContextOps
import uk.gov.hmrc.http.UpstreamErrorResponse
import uk.gov.hmrc.http.client.HttpClientV2

import javax.inject.Inject
import javax.inject.Singleton
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

@Singleton
class TaxEnrolmentsConnector @Inject() (
  appConfig: AppConfig,
  http: HttpClientV2
)(using
  ec: ExecutionContext
):

  private val baseUrl: String = appConfig.taxEnrolmentsBaseUrl

  // ES8
  def allocateAgentEnrolment(
    arn: Arn,
    regime: AgentRegime,
    groupId: GroupId,
    agentReference: AgentReference,
    adminCredId: CredId
  )(using RequestHeader): Future[Done] =
    val enrolmentKey = s"${regime.enrolmentKey}~${regime.agentReferenceKey}~${agentReference.value}"

    http
      .post(url"$baseUrl/tax-enrolments/groups/${groupId.value}/enrolments/$enrolmentKey")
      .withBody(Json.toJson(Es8Request(
        adminCredId.value,
        "principal",
        verifiers = Seq(EspKnownFact("AgentReferenceNumber", arn.value))
      )))
      .execute[HttpResponse]
      .map: response =>
        response.status match
          case CREATED => Done
          case status =>
            throw UpstreamErrorResponse(
              response.body,
              status,
              status
            )

  // ES6
  def createKnownFacts(
    regime: AgentRegime,
    agentReference: AgentReference,
    knownFacts: Seq[EspKnownFact]
  )(using RequestHeader): Future[Done] =
    val knownFactsRequest = KnownFactsRequest(knownFacts)

    http
      .put(url"$baseUrl/tax-enrolments/enrolments/${regime.enrolmentKey}~${regime.agentReferenceKey}~${agentReference.value}")
      .withBody(Json.toJson(knownFactsRequest))
      .execute[HttpResponse]
      .map: response =>
        response.status match
          case NO_CONTENT => Done
          case status =>
            throw UpstreamErrorResponse(
              response.body,
              status,
              status
            )
