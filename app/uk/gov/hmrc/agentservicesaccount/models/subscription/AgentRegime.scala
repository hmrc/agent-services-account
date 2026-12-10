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

package uk.gov.hmrc.agentservicesaccount.models.subscription

import play.api.libs.json.Format
import uk.gov.hmrc.agentservicesaccount.utils.EnumFormat

sealed trait UsesRobotics // Used to control which agent regimes are sent down to robotics
sealed trait HasMapping // Used to control which agent regimes may have entries in the mapping database
sealed trait AsyncSubscription // Used to control which agent regimes are processed asynchronously by the backend
sealed trait SyncSubscription // Used to control which agent regimes are processed synchronously by the backend

enum AgentRegime:
  self: AsyncSubscription | SyncSubscription => // At least one of these traits must be mixed in

  case PAYE
  extends AgentRegime
  with HasMapping
  with AsyncSubscription

  case SA
  extends AgentRegime
  with UsesRobotics
  with HasMapping
  with AsyncSubscription

  case CT
  extends AgentRegime
  with UsesRobotics
  with HasMapping
  with AsyncSubscription

  case STT
  extends AgentRegime
  with SyncSubscription

  // Service name
  def enrolmentKey: String =
    this match {
      case PAYE => "IR-PAYE-AGENT"
      case SA => "IR-SA-AGENT"
      case CT => "IR-CT-AGENT"
      case STT => "HMRC-STT-AGENT"
    }

  // Often called agent code
  def agentReferenceKey: String =
    this match {
      case PAYE => "IRAgentReference"
      case SA => "IRAgentReference"
      case CT => "IRAgentReference"
      case STT => "STTID"
    }

  def mappingKey: String =
    this match {
      case PAYE => "paye"
      case SA => "sa"
      case CT => "ct"
      case _ => throw new RuntimeException(s"Attempted to get mapping key for regime $this which does not support mapping")
    }

object AgentRegime:
  given Format[AgentRegime] = EnumFormat.enumFormat
