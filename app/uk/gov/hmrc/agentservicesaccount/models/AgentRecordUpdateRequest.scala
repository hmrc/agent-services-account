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

sealed trait AgentRecordUpdateRequest

case class AmlsUpdateRequest(
  amlsDetails: AmlsDetails
)
extends AgentRecordUpdateRequest

case class AgencyDetailsUpdateRequest(
  agencyDetails: AgencyDetails
)
extends AgentRecordUpdateRequest

case class ReriskStatusUpdateRequest(
  reriskStatus: UpstreamReriskStatus
)
extends AgentRecordUpdateRequest

object AgentRecordUpdateRequest:

  private val updateReads: Seq[(String, Reads[AgentRecordUpdateRequest])] = Seq(
    "amlsDetails" -> (__ \ "amlsDetails").read[AmlsDetails].map(AmlsUpdateRequest.apply),
    "agencyDetails" -> (__ \ "agencyDetails").read[AgencyDetails].map(AgencyDetailsUpdateRequest.apply),
    "reriskStatus" -> (__ \ "reriskStatus").read[UpstreamReriskStatus].map(ReriskStatusUpdateRequest.apply)
  )

  given Reads[AgentRecordUpdateRequest] = Reads { json =>
    // Builds a sequence of all fields  present in the json request and their reads
    val present = updateReads.filter { case (field, _) =>
      (json \ field).toOption.exists(_ != JsNull)
    }
    // Matches against one (and only one) present field and its reads, any other case (no fields, more than one, parsing error) are caught by the wildcard
    present match {
      case Seq((_, reads)) => reads.reads(json)
      case _ => JsError("Invalid update request: exactly one update section must be provided")
    }
  }
