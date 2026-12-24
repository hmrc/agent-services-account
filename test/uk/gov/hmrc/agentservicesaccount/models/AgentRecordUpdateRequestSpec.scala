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

package uk.gov.hmrc.agentservicesaccount.models

import play.api.libs.json.*
import uk.gov.hmrc.agentmtdidentifiers.model.Utr
import uk.gov.hmrc.agentservicesaccount.models.AmlsDetails.*
import uk.gov.hmrc.agentservicesaccount.models.HipAmendPayload.toHipAmendPayload
import uk.gov.hmrc.agentservicesaccount.models.UpdateStatus.ACCEPTED
import uk.gov.hmrc.agentservicesaccount.utils.UnitSpec

class AgentRecordUpdateRequestSpec
extends UnitSpec {

  val oldRecord = AgentDetailsResponse(
    uniqueTaxReference = Some(Utr("1234567890")),
    agencyDetails = Some(AgencyDetails(
      agencyName = Some("Old Agency Name"),
      agencyEmail = Some("test@email.com"),
      agencyTelephone = Some("07123456789"),
      agencyAddress = Some(BusinessAddress(
        addressLine1 = "Old Address Line 1",
        addressLine2 = Some("Old Address Line 2"),
        addressLine3 = Some("Old Address Line 3"),
        postalCode = Some("AA1 1AA"),
        countryCode = "GB"
      ))
    )),
    amlsDetails = Some(AmlsDetails(
      supervisoryBody = SupervisoryBody("SRA"),
      membershipNumber = MembershipNumber("XAML00000123456"),
      evidenceObjectReference = Some(EvidenceObjectReference("old-ref-456"))
    )),
    suspensionDetails = None,
    isAnIndividual = None
  )

  "UpdateStatus" should {
    "serialise to JSON strings" in {
      Json.toJson(UpdateStatus.ACCEPTED) shouldBe JsString("ACCEPTED")
      Json.toJson(UpdateStatus.REJECTED) shouldBe JsString("REJECTED")
      Json.toJson(UpdateStatus.PENDING) shouldBe JsString("PENDING")
      Json.toJson(UpdateStatus.REQUIRED) shouldBe JsString("REQUIRED")
    }

    "deserialise from JSON strings" in {
      JsString("ACCEPTED").as[UpdateStatus] shouldBe UpdateStatus.ACCEPTED
      JsString("REQUIRED").as[UpdateStatus] shouldBe UpdateStatus.REQUIRED
    }

    "fail to deserialise unknown values" in {
      JsString("UNKNOWN").validate[UpdateStatus] shouldBe a[JsError]
    }
  }

  "AmlsDetails" should {
    "serialise and deserialise with all fields" in {
      val amls = AmlsDetails(
        supervisoryBody = SupervisoryBody("SRA"),
        membershipNumber = MembershipNumber("XAML00000123456"),
        evidenceObjectReference = Some(EvidenceObjectReference("f28047ef-33f9-482e-a76a-ec4304de7b62"))
      )
      val json = Json.toJson(amls)
      (json \ "supervisoryBody").as[String] shouldBe "SRA"
      (json \ "membershipNumber").as[String] shouldBe "XAML00000123456"
      (json \ "evidenceObjectReference").as[String] shouldBe "f28047ef-33f9-482e-a76a-ec4304de7b62"
      json.as[AmlsDetails] shouldBe amls
    }

    "serialise and deserialise without evidenceObjectReference" in {
      val amls = AmlsDetails(
        supervisoryBody = SupervisoryBody("SRA"),
        membershipNumber = MembershipNumber("XAML00000123456")
      )
      val json = Json.toJson(amls)
      (json \ "evidenceObjectReference").toOption shouldBe None
      json.as[AmlsDetails] shouldBe amls
    }
  }

  "AgentRecordUpdateRequest" should {
    "parse with amlsDetails only" in {
      val json = Json.obj(
        "amlsDetails" -> Json.obj(
          "supervisoryBody" -> "SRA",
          "membershipNumber" -> "XAML00000123456"
        )
      )
      val request = json.as[AgentRecordUpdateRequest]
      request shouldBe AmlsUpdateRequest(
        AmlsDetails(
          supervisoryBody = SupervisoryBody("SRA"),
          membershipNumber = MembershipNumber("XAML00000123456"),
          evidenceObjectReference = None
        )
      )
    }

    "parse with agencyDetails only" in {
      val json = Json.obj(
        "agencyDetails" -> Json.obj(
          "agencyName" -> "Test Agency",
          "agencyEmail" -> "test@example.com"
        )
      )
      val request = json.as[AgentRecordUpdateRequest]
      request shouldBe AgencyDetailsUpdateRequest(
        AgencyDetails(
          agencyName = Some("Test Agency"),
          agencyEmail = Some("test@example.com"),
          agencyTelephone = None,
          agencyAddress = None
        )
      )
    }

    "parse with reriskStatus only" in {
      Json.obj("reriskStatus" -> "REQUIRED").as[AgentRecordUpdateRequest] shouldBe
        ReriskStatusUpdateRequest(UpstreamReriskStatus.REQUIRED)
    }

    "reject invalid reriskStatus" in {
      val error = Json.obj("reriskStatus" -> "UNKNOWN").validate[AgentRecordUpdateRequest].asInstanceOf[JsError]
      error.errors.head._1 shouldBe (__ \ "reriskStatus")
      error.toString should include("UNKNOWN")
      Json.obj("reriskStatus" -> 123).validate[AgentRecordUpdateRequest] shouldBe a[JsError]
    }

    "fail to parse with multiple sections" in {
      val json = Json.obj(
        "amlsDetails" -> Json.obj(
          "supervisoryBody" -> "SRA",
          "membershipNumber" -> "XAML00000123456"
        ),
        "agencyDetails" -> Json.obj(
          "agencyName" -> "Test Agency"
        ),
        "reriskStatus" -> "REQUIRED"
      )
      val request = json.validate[AgentRecordUpdateRequest]
      request shouldBe a[JsError]
    }

    "fail to parse with no sections" in {
      val json = Json.obj()
      val request = json.validate[AgentRecordUpdateRequest]
      request shouldBe a[JsError]

    }

    "fail to parse with invalid json" in {
      val json = Json.obj(
        "amlsDetails" -> "invalid"
      )
      val request = json.validate[AgentRecordUpdateRequest]
      request shouldBe a[JsError]
    }
  }

  "toHipAmendPayload" should {

    val agencyDetails = AgencyDetails(
      agencyName = Some("Test Agency"),
      agencyEmail = Some("test@example.com"),
      agencyTelephone = Some("07123456789"),
      agencyAddress = Some(BusinessAddress(
        addressLine1 = "1 High Street",
        addressLine2 = Some("Floor 2"),
        postalCode = Some("TF1 1AA"),
        countryCode = "GB"
      ))
    )

    val amlsDetails = AmlsDetails(
      supervisoryBody = SupervisoryBody("SRA"),
      membershipNumber = MembershipNumber("XAML00000123456"),
      evidenceObjectReference = Some(EvidenceObjectReference("f28047ef-33f9-482e-a76a-ec4304de7b62"))
    )

    val reriskStatus = UpstreamReriskStatus.REQUIRED

    def assertAmlsDetailsSameAsOldRecordInPayload(
      hipAmendPayload: HipAmendPayload,
      oldRecord: AgentDetailsResponse
    ): Unit = {
      hipAmendPayload.supervisoryBody shouldBe oldRecord.amlsDetails.map(_.supervisoryBody)
      hipAmendPayload.membershipNumber shouldBe oldRecord.amlsDetails.map(_.membershipNumber)
      hipAmendPayload.evidenceObjectReference shouldBe oldRecord.amlsDetails.flatMap(_.evidenceObjectReference)
    }

    def assertAgencyNameTelephoneEmailSameAsOldRecordInPayload(
      hipAmendPayload: HipAmendPayload,
      oldRecord: AgentDetailsResponse
    ): Unit = {
      hipAmendPayload.name shouldBe oldRecord.agencyDetails.flatMap(_.agencyName)
      hipAmendPayload.phone shouldBe oldRecord.agencyDetails.flatMap(_.agencyTelephone)
      hipAmendPayload.email shouldBe oldRecord.agencyDetails.flatMap(_.agencyEmail)
    }

    def assertAgencyAddressSameAsOldRecordInPayload(
      hipAmendPayload: HipAmendPayload,
      oldRecord: AgentDetailsResponse
    ): Unit = {
      hipAmendPayload.addr1 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).map(_.addressLine1)
      hipAmendPayload.addr2 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.addressLine2)
      hipAmendPayload.addr3 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.addressLine3)
      hipAmendPayload.addr4 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.addressLine4)
      hipAmendPayload.postcode shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.postalCode)
      hipAmendPayload.country shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).map(_.countryCode)
    }

    def assertMMTARFieldsSetAsAcceptedInPayload(hipAmendPayload: HipAmendPayload): Unit = {
      hipAmendPayload.updateDetailsStatus shouldBe Some(ACCEPTED)
      hipAmendPayload.amlSupervisionUpdateStatus shouldBe Some(ACCEPTED)
      hipAmendPayload.directorPartnerUpdateStatus shouldBe Some(ACCEPTED)
      hipAmendPayload.acceptNewTermsStatus shouldBe Some(ACCEPTED)
      hipAmendPayload.reriskStatus shouldBe Some(ACCEPTED)
    }

    def assertMMTARFieldsSetAsAcceptedInPayloadExceptReriskStatus(hipAmendPayload: HipAmendPayload): Unit = {
      hipAmendPayload.updateDetailsStatus shouldBe Some(ACCEPTED)
      hipAmendPayload.amlSupervisionUpdateStatus shouldBe Some(ACCEPTED)
      hipAmendPayload.directorPartnerUpdateStatus shouldBe Some(ACCEPTED)
      hipAmendPayload.acceptNewTermsStatus shouldBe Some(ACCEPTED)
    }

    def assertAllFieldsSameAsOldRecordInPayloadExceptMMTARFields(
      hipAmendPayload: HipAmendPayload,
      oldRecord: AgentDetailsResponse
    ): Unit = {
      hipAmendPayload.name shouldBe oldRecord.agencyDetails.flatMap(_.agencyName)
      hipAmendPayload.addr1 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).map(_.addressLine1)
      hipAmendPayload.addr2 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.addressLine2)
      hipAmendPayload.addr3 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.addressLine3)
      hipAmendPayload.addr4 shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.addressLine4)
      hipAmendPayload.postcode shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).flatMap(_.postalCode)
      hipAmendPayload.country shouldBe oldRecord.agencyDetails.flatMap(_.agencyAddress).map(_.countryCode)
      hipAmendPayload.email shouldBe oldRecord.agencyDetails.flatMap(_.agencyEmail)
      hipAmendPayload.phone shouldBe oldRecord.agencyDetails.flatMap(_.agencyTelephone)
      hipAmendPayload.supervisoryBody shouldBe oldRecord.amlsDetails.map(_.supervisoryBody)
      hipAmendPayload.membershipNumber shouldBe oldRecord.amlsDetails.map(_.membershipNumber)
      hipAmendPayload.evidenceObjectReference shouldBe oldRecord.amlsDetails.flatMap(_.evidenceObjectReference)
    }

    "return correct HipAmendPayload when passed AmlsUpdateRequest" in:
      val agentRecordUpdateRequest: AgentRecordUpdateRequest = AmlsUpdateRequest(amlsDetails)
      val hipAmendPayload = agentRecordUpdateRequest.toHipAmendPayload(oldRecord)

      hipAmendPayload.supervisoryBody shouldBe Some(amlsDetails.supervisoryBody.toString)
      hipAmendPayload.membershipNumber shouldBe Some(amlsDetails.membershipNumber.toString)
      hipAmendPayload.evidenceObjectReference shouldBe amlsDetails.evidenceObjectReference

      assertAgencyNameTelephoneEmailSameAsOldRecordInPayload(hipAmendPayload, oldRecord)
      assertAgencyAddressSameAsOldRecordInPayload(hipAmendPayload, oldRecord)
      assertMMTARFieldsSetAsAcceptedInPayload(hipAmendPayload)

    "return correct HipAmendPayload when passed AgencyDetailsUpdateRequest with name, phone, email only updated" in:
      val agencyDetailsNoAddress = agencyDetails.copy(agencyAddress = None)
      val agencyDetailsUpdateRequestNoAddress: AgentRecordUpdateRequest = AgencyDetailsUpdateRequest(agencyDetailsNoAddress)
      val hipAmendPayload = agencyDetailsUpdateRequestNoAddress.toHipAmendPayload(oldRecord)

      hipAmendPayload.name shouldBe agencyDetails.agencyName
      hipAmendPayload.email shouldBe agencyDetails.agencyEmail
      hipAmendPayload.phone shouldBe agencyDetails.agencyTelephone

      assertAmlsDetailsSameAsOldRecordInPayload(hipAmendPayload, oldRecord)
      assertAgencyAddressSameAsOldRecordInPayload(hipAmendPayload, oldRecord)
      assertMMTARFieldsSetAsAcceptedInPayload(hipAmendPayload)

    "return correct HipAmendPayload when passed AgencyDetailsUpdateRequest with address only updated" in:
      val agencyDetailsAddressOnly = AgencyDetails(
        None,
        None,
        None,
        agencyDetails.agencyAddress
      )
      val agencyDetailsUpdateRequestAddressOnly: AgentRecordUpdateRequest = AgencyDetailsUpdateRequest(agencyDetailsAddressOnly)
      val hipAmendPayload = agencyDetailsUpdateRequestAddressOnly.toHipAmendPayload(oldRecord)

      hipAmendPayload.addr1 shouldBe agencyDetails.agencyAddress.map(_.addressLine1)
      hipAmendPayload.addr2 shouldBe agencyDetails.agencyAddress.flatMap(_.addressLine2)
      hipAmendPayload.addr3 shouldBe agencyDetails.agencyAddress.flatMap(_.addressLine3)
      hipAmendPayload.addr4 shouldBe agencyDetails.agencyAddress.flatMap(_.addressLine4)
      hipAmendPayload.postcode shouldBe agencyDetails.agencyAddress.flatMap(_.postalCode)
      hipAmendPayload.country shouldBe agencyDetails.agencyAddress.map(_.countryCode)

      assertAmlsDetailsSameAsOldRecordInPayload(hipAmendPayload, oldRecord)
      assertAgencyNameTelephoneEmailSameAsOldRecordInPayload(hipAmendPayload, oldRecord)
      assertMMTARFieldsSetAsAcceptedInPayload(hipAmendPayload)

    "return correct HipAmendPayload when passed AgencyDetailsUpdateRequest with all fields updated" in:
      val agencyDetailsUpdateRequest: AgentRecordUpdateRequest = AgencyDetailsUpdateRequest(agencyDetails)
      val hipAmendPayload = agencyDetailsUpdateRequest.toHipAmendPayload(oldRecord)

      hipAmendPayload.name shouldBe agencyDetails.agencyName
      hipAmendPayload.email shouldBe agencyDetails.agencyEmail
      hipAmendPayload.phone shouldBe agencyDetails.agencyTelephone
      hipAmendPayload.addr1 shouldBe agencyDetails.agencyAddress.map(_.addressLine1)
      hipAmendPayload.addr2 shouldBe agencyDetails.agencyAddress.flatMap(_.addressLine2)
      hipAmendPayload.addr3 shouldBe agencyDetails.agencyAddress.flatMap(_.addressLine3)
      hipAmendPayload.addr4 shouldBe agencyDetails.agencyAddress.flatMap(_.addressLine4)
      hipAmendPayload.postcode shouldBe agencyDetails.agencyAddress.flatMap(_.postalCode)
      hipAmendPayload.country shouldBe agencyDetails.agencyAddress.map(_.countryCode)

      assertAmlsDetailsSameAsOldRecordInPayload(hipAmendPayload, oldRecord)
      assertMMTARFieldsSetAsAcceptedInPayload(hipAmendPayload)

    "return correct HipAmendPayload when passed ReriskStatusUpdateRequest with reriskStatus only updated" in:
      val reriskStatusUpdateRequest = ReriskStatusUpdateRequest(reriskStatus)
      val hipAmendPayload = reriskStatusUpdateRequest.toHipAmendPayload(oldRecord)

      hipAmendPayload.reriskStatus shouldBe Some(UpdateStatus.REQUIRED)

      assertAllFieldsSameAsOldRecordInPayloadExceptMMTARFields(hipAmendPayload, oldRecord)
      assertMMTARFieldsSetAsAcceptedInPayloadExceptReriskStatus(hipAmendPayload)

    "map every request rerisk status to the corresponding HIP status" in {
      val statuses = Seq(
        UpstreamReriskStatus.ACCEPTED -> UpdateStatus.ACCEPTED,
        UpstreamReriskStatus.REJECTED -> UpdateStatus.REJECTED,
        UpstreamReriskStatus.PENDING -> UpdateStatus.PENDING,
        UpstreamReriskStatus.REQUIRED -> UpdateStatus.REQUIRED
      )
      statuses.foreach { case (requestStatus, hipStatus) =>
        val request = Json.obj("reriskStatus" -> requestStatus.toString).as[AgentRecordUpdateRequest]
        request.toHipAmendPayload(oldRecord).reriskStatus shouldBe Some(hipStatus)
      }
    }

    "should only have None fields in JSON output where old record has None fields" in {
      val request = AmlsUpdateRequest(AmlsDetails(
        supervisoryBody = SupervisoryBody("SRA"),
        membershipNumber = MembershipNumber("XAML00000123456")
      ))

      val payload = request.toHipAmendPayload(oldRecord)

      val fields = Json.toJson(payload).as[JsObject].keys

      fields should contain("supervisoryBody")
      fields should contain("membershipNumber")
      fields should contain("name")
      fields should contain("addr1")
      fields should contain("addr2")
      fields should contain("addr3")
      fields should not contain "addr4"
      fields should contain("postcode")
      fields should contain("updateDetailsStatus")
      fields should contain("amlSupervisionUpdateStatus")
      fields should contain("directorPartnerUpdateStatus")
    }

  }

  "HipAmendResponse" should {
    "deserialise from HIP success response" in {
      val json = Json.parse("""{"success":{"processingDate":"2024-07-15T09:30:47Z"}}""")
      val response = json.as[HipAmendResponse]
      response.success.processingDate shouldBe "2024-07-15T09:30:47Z"
    }
  }

}
