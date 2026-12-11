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

package uk.gov.hmrc.agentservicesaccount.stubs

import com.github.tomakehurst.wiremock.client.WireMock.*
import com.github.tomakehurst.wiremock.stubbing.StubMapping
import play.api.http.Status.CREATED
import play.api.http.Status.NO_CONTENT
import play.api.libs.json.Json
import uk.gov.hmrc.agentservicesaccount.models.CredId
import uk.gov.hmrc.agentservicesaccount.models.GroupId
import uk.gov.hmrc.agentservicesaccount.models.EspKnownFact

trait TaxEnrolmentsStubs:

  private def es6Path(enrolmentKey: String): String = s"/tax-enrolments/enrolments/$enrolmentKey"

  private def es8Path(
    groupId: GroupId,
    enrolmentKey: String
  ): String = s"/tax-enrolments/groups/${groupId.value}/enrolments/$enrolmentKey"

  def givenEs6Call(
    enrolmentKey: String,
    expectedKnownFacts: Seq[EspKnownFact],
    status: Int = NO_CONTENT,
    responseBody: String = ""
  ): StubMapping = stubFor(
    put(urlEqualTo(es6Path(enrolmentKey)))
      .withRequestBody(equalToJson(Json.obj(
        "verifiers" -> expectedKnownFacts.map(fact => Json.obj("key" -> fact.key, "value" -> fact.value))
      ).toString))
      .willReturn(aResponse().withStatus(status).withBody(responseBody))
  )

  def givenEs8Call(
    groupId: GroupId,
    enrolmentKey: String,
    verifiers: Seq[EspKnownFact],
    expectedCredId: CredId,
    status: Int = CREATED,
    responseBody: String = ""
  ): StubMapping = stubFor(
    post(urlEqualTo(es8Path(groupId, enrolmentKey)))
      .withRequestBody(equalToJson(Json.obj(
        "userId" -> expectedCredId.value,
        "type" -> "principal",
        "verifiers" -> verifiers.map(fact => Json.obj("key" -> fact.key, "value" -> fact.value))
      ).toString))
      .willReturn(aResponse().withStatus(status).withBody(responseBody))
  )

  def verifyEs6Call(enrolmentKey: String): Unit = verify(1, putRequestedFor(urlEqualTo(es6Path(enrolmentKey))))

  def verifyEs8Call(
    groupId: GroupId,
    enrolmentKey: String
  ): Unit = verify(1, postRequestedFor(urlEqualTo(es8Path(groupId, enrolmentKey))))

  def verifyNoEs8Calls(): Unit = verify(0, postRequestedFor(urlPathMatching("/tax-enrolments/groups/.*")))

  def verifyNoTaxEnrolmentsCalls(): Unit = verify(0, anyRequestedFor(urlPathMatching("/tax-enrolments/.*")))
