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
import org.scalatest.Inside.inside
import play.api.http.Status.BAD_REQUEST
import play.api.http.Status.CONFLICT
import play.api.mvc.RequestHeader
import play.api.test.FakeRequest
import uk.gov.hmrc.agentmtdidentifiers.model.Arn
import uk.gov.hmrc.agentservicesaccount.models.CredId
import uk.gov.hmrc.agentservicesaccount.models.GroupId
import uk.gov.hmrc.agentservicesaccount.models.EspKnownFact
import uk.gov.hmrc.agentservicesaccount.models.subscription.AgentReference
import uk.gov.hmrc.agentservicesaccount.models.subscription.AgentRegime.STT
import uk.gov.hmrc.agentservicesaccount.stubs.TaxEnrolmentsStubs
import uk.gov.hmrc.agentservicesaccount.utils.ComponentSpecHelper
import uk.gov.hmrc.http.UpstreamErrorResponse

class TaxEnrolmentsConnectorISpec
extends ComponentSpecHelper
with TaxEnrolmentsStubs:

  private given RequestHeader = FakeRequest()

  private lazy val connector = app.injector.instanceOf[TaxEnrolmentsConnector]
  private val agentReference = AgentReference("XASTC0123456789")
  private val enrolmentKey = s"HMRC-STT-AGENT~STTID~${agentReference.value}"
  private val groupId = GroupId("test-group-id")
  private val adminCredId = CredId("test-admin-cred-id")
  private val arn = Arn("AARN0000001")
  private val knownFacts = Seq(EspKnownFact("AgentReferenceNumber", arn.value))

  "ES6 createKnownFacts" should:
    "send the known-facts verifiers and return Done on 204" in:
      givenEs6Call(enrolmentKey, knownFacts)

      connector.createKnownFacts(
        STT,
        agentReference,
        knownFacts
      ).futureValue shouldBe Done
      verifyEs6Call(enrolmentKey)

    "fail with the upstream status and response body when Tax Enrolments rejects the request" in:
      val responseBody = """{"code":"INVALID_KNOWN_FACTS"}"""
      givenEs6Call(
        enrolmentKey,
        knownFacts,
        BAD_REQUEST,
        responseBody
      )

      inside(connector.createKnownFacts(
        STT,
        agentReference,
        knownFacts
      ).failed.futureValue) {
        case error: UpstreamErrorResponse =>
          error.statusCode shouldBe BAD_REQUEST
          error.reportAs shouldBe BAD_REQUEST
          error.message shouldBe responseBody
      }

  "ES8 allocateAgentEnrolment" should:
    "request an activated principal enrolment for the admin and return Done on 201" in:
      givenEs8Call(
        groupId,
        enrolmentKey,
        knownFacts,
        adminCredId
      )

      connector.allocateAgentEnrolment(
        arn,
        STT,
        groupId,
        agentReference,
        adminCredId
      ).futureValue shouldBe Done
      verifyEs8Call(groupId, enrolmentKey)

    "fail with the upstream status and response body when the enrolment is already allocated" in:
      val responseBody = """{"code":"ENROLMENT_ALREADY_ALLOCATED"}"""
      givenEs8Call(
        groupId,
        enrolmentKey,
        knownFacts,
        adminCredId,
        CONFLICT,
        responseBody
      )

      inside(connector.allocateAgentEnrolment(
        arn,
        STT,
        groupId,
        agentReference,
        adminCredId
      ).failed.futureValue) {
        case error: UpstreamErrorResponse =>
          error.statusCode shouldBe CONFLICT
          error.reportAs shouldBe CONFLICT
          error.message shouldBe responseBody
      }
