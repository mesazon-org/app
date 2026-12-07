package io.mesazon.gateway.validation.service

import cats.data.NonEmptyChain
import cats.syntax.all.*
import io.mesazon.domain.gateway.*
import io.mesazon.domain.gateway.ServiceError.BadRequestError.InvalidFieldError
import io.mesazon.domain.waha
import io.mesazon.gateway.smithy
import io.mesazon.gateway.validation.domain.{DomainValidator, WahaPhoneNumberDomainValidator}
import zio.*

final class WahaServiceValidator(
    wahaPhoneNumberValidator: WahaPhoneNumberDomainValidator
) extends ServiceValidator[smithy.WahaMessageTextRequest, WahaMessage] {

  val domainValidator: DomainValidator[smithy.WahaMessageTextRequest, WahaMessage] = { wahaMessageTextRequest =>
    val fields = List(
      wahaMessageTextRequest.payload.from,
      wahaMessageTextRequest.payload.data.info.sender,
      wahaMessageTextRequest.payload.data.info.senderAlt,
    )

    val validateWahaUserAccountID =
      validateRequiredFields("payload", fields, waha.UserAccountID.either)

    val validateWahaWhatsAppPhoneNumber =
      validateRequiredFields("payload", fields, waha.WhatsAppPhoneNumber.either)

    val validateWahaChatID =
      validateRequiredFields("payload", fields, waha.ChatID.either)

    val validateWahaWhatsAppPhoneNumberCal =
      validateWahaUserAccountID
        .map(waha.WhatsAppPhoneNumber.fromUserAccountID)
        .orElse(validateWahaChatID.map(waha.WhatsAppPhoneNumber.fromChatID))
        .orElse(validateWahaWhatsAppPhoneNumber)

    val validateWahaUserAccountIDCal =
      validateWahaWhatsAppPhoneNumber
        .map(waha.UserAccountID.fromWhatsAppPhoneNumber)
        .orElse(validateWahaChatID.map(waha.UserAccountID.fromChatID))
        .orElse(validateWahaUserAccountID)

    val validateWahaChatIDCal =
      validateWahaUserAccountID
        .map(waha.ChatID.fromUserAccountID)
        .orElse(validateWahaWhatsAppPhoneNumber.map(waha.ChatID.fromWhatsAppPhoneNumber))
        .orElse(validateWahaChatID)

    ZIO
      .foreach(validateWahaUserAccountIDCal.toOption.map(waha.WahaPhone.fromUserAccountID))(wahaPhone =>
        wahaPhoneNumberValidator.validate(wahaPhone).map(prependPathSegments("payload"))
      )
      .map(
        _.getOrElse(
          NonEmptyChain
            .one(InvalidFieldError(FieldInfo.fromPathSegments("payload"), "Empty user account id", ""))
            .invalid
        )
      )
      .map(validatedPhoneNumber =>
        (
          validateRequiredFields("payload", fields, waha.UserID.either),
          prependPathSegments("payload")(
            validateRequiredField("id", wahaMessageTextRequest.payload.id, waha.MessageID.either)
          ),
          validateWahaChatIDCal,
          validateWahaUserAccountIDCal,
          validateWahaWhatsAppPhoneNumberCal,
          prependPathSegments("payload", "_data", "Info")(
            validateRequiredField("PushName", wahaMessageTextRequest.payload.data.info.pushName, waha.FullName.either)
          ),
          prependPathSegments("payload")(
            validateRequiredField("body", wahaMessageTextRequest.payload.body, waha.MessageText.either)
          ),
          validatedPhoneNumber.map(_.phoneNumberE164),
        ).mapN(WahaMessage.apply)
      )
  }
}

object WahaServiceValidator {

  val live = ZLayer.derive[WahaServiceValidator]
}
