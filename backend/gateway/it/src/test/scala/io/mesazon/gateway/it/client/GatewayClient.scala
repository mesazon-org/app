package io.mesazon.gateway.it.client

import com.dimafeng.testcontainers.*
import com.github.plokhotnyuk.jsoniter_scala.core.*
import com.github.plokhotnyuk.jsoniter_scala.macros.*
import fs2.io.net.Network
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient.GatewayClientConfig
import io.mesazon.gateway.json.tapir.given
import io.mesazon.gateway.smithy
import org.testcontainers.containers.wait.strategy.Wait
import smithy4s.Nullable
import sttp.client4.*
import sttp.client4.jsoniter.*
import sttp.model.*
import zio.*
import zio.interop.catz.*

import scala.util.chaining.scalaUtilChainingOps

case class GatewayClient(config: GatewayClientConfig, sttpBackend: Backend[Task]) {
  import config.*

  private inline val OrganizationIDHeader    = "X-Organization-ID"
  private inline val FileNameHeader          = "X-File-Name"
  private inline val ProcessingMessageHeader = "X-Processing-Message"
  private inline val CatalogueItemIDHeader   = "X-Catalogue-Item-ID"

  given JsonValueCodec[smithy.OnboardStage] = new JsonValueCodec[smithy.OnboardStage] {
    override def decodeValue(in: JsonReader, default: smithy.OnboardStage): smithy.OnboardStage = {
      val onboardStageRaw = in.readString(null)
      smithy.OnboardStage
        .fromString(onboardStageRaw)
        .getOrElse(in.decodeError(s"Unknown OnboardStage: [$onboardStageRaw]"))
    }

    override def encodeValue(onboardStage: smithy.OnboardStage, out: JsonWriter): Unit =
      out.writeVal(onboardStage.stringValue)

    override def nullValue: smithy.OnboardStage = null
  }

  given JsonValueCodec[smithy.OrganizationUserRole] = new JsonValueCodec[smithy.OrganizationUserRole] {
    override def decodeValue(in: JsonReader, default: smithy.OrganizationUserRole): smithy.OrganizationUserRole = {
      val organizationUserRoleRaw = in.readString(null)
      smithy.OrganizationUserRole
        .fromString(organizationUserRoleRaw)
        .getOrElse(in.decodeError(s"Unknown OrganizationUserRole: [$organizationUserRoleRaw]"))
    }

    override def encodeValue(organizationUserRole: smithy.OrganizationUserRole, out: JsonWriter): Unit =
      out.writeVal(organizationUserRole.stringValue)

    override def nullValue: smithy.OrganizationUserRole = null
  }

  given JsonValueCodec[smithy.AddressType] = new JsonValueCodec[smithy.AddressType] {
    override def decodeValue(in: JsonReader, default: smithy.AddressType): smithy.AddressType = {
      val addressTypeRaw = in.readString(null)
      smithy.AddressType
        .fromString(addressTypeRaw)
        .getOrElse(in.decodeError(s"Unknown AddressType: [$addressTypeRaw]"))
    }

    override def encodeValue(addressType: smithy.AddressType, out: JsonWriter): Unit =
      out.writeVal(addressType.stringValue)

    override def nullValue: smithy.AddressType = null
  }

  given JsonValueCodec[smithy.OrganizationStage] = new JsonValueCodec[smithy.OrganizationStage] {
    override def decodeValue(in: JsonReader, default: smithy.OrganizationStage): smithy.OrganizationStage = {
      val organizationStageRaw = in.readString(null)
      smithy.OrganizationStage
        .fromString(organizationStageRaw)
        .getOrElse(in.decodeError(s"Unknown OrganizationStage: [$organizationStageRaw]"))
    }

    override def encodeValue(organizationStage: smithy.OrganizationStage, out: JsonWriter): Unit =
      out.writeVal(organizationStage.stringValue)

    override def nullValue: smithy.OrganizationStage = null
  }

  given JsonValueCodec[smithy.SignUpEmailPostRequest]       = JsonCodecMaker.make[smithy.SignUpEmailPostRequest]
  given JsonValueCodec[smithy.SignUpVerifyEmailPostRequest] = JsonCodecMaker.make[smithy.SignUpVerifyEmailPostRequest]
  given JsonValueCodec[smithy.OnboardPasswordPostRequest]   = JsonCodecMaker.make[smithy.OnboardPasswordPostRequest]
  given JsonValueCodec[smithy.OnboardDetailsPostRequest]    = JsonCodecMaker.make[smithy.OnboardDetailsPostRequest]
  given JsonValueCodec[smithy.ForgotPasswordPostRequest]    = JsonCodecMaker.make[smithy.ForgotPasswordPostRequest]
  given JsonValueCodec[smithy.TokenRefreshPostRequest]      = JsonCodecMaker.make[smithy.TokenRefreshPostRequest]
  given JsonValueCodec[smithy.OrganizationManagementOrganizationPostRequest] =
    JsonCodecMaker.make[smithy.OrganizationManagementOrganizationPostRequest]
  given JsonValueCodec[smithy.ForgotPasswordResetPostRequest] =
    JsonCodecMaker.make[smithy.ForgotPasswordResetPostRequest]
  given JsonValueCodec[smithy.ForgotPasswordVerifyOTPPostRequest] =
    JsonCodecMaker.make[smithy.ForgotPasswordVerifyOTPPostRequest]
  given JsonValueCodec[smithy.OnboardVerifyPhoneNumberPostRequest] =
    JsonCodecMaker.make[smithy.OnboardVerifyPhoneNumberPostRequest]
  given JsonValueCodec[smithy.UserManagementUserPutRequest] =
    JsonCodecMaker.make[smithy.UserManagementUserPutRequest]
  given JsonValueCodec[smithy.UserManagementUserPhoneNumberPutRequest] =
    JsonCodecMaker.make[smithy.UserManagementUserPhoneNumberPutRequest]
  given JsonValueCodec[smithy.UserManagementUserPhoneNumberVerifyPutRequest] =
    JsonCodecMaker.make[smithy.UserManagementUserPhoneNumberVerifyPutRequest]
  given JsonValueCodec[smithy.UserManagementUserArchiveVerifyPutRequest] =
    JsonCodecMaker.make[smithy.UserManagementUserArchiveVerifyPutRequest]
  given JsonValueCodec[smithy.UserManagementUserPasswordPutRequest] =
    JsonCodecMaker.make[smithy.UserManagementUserPasswordPutRequest]

  given JsonValueCodec[smithy.CustomerType] = new JsonValueCodec[smithy.CustomerType] {
    override def decodeValue(in: JsonReader, default: smithy.CustomerType): smithy.CustomerType = {
      val customerTypeRaw = in.readString(null)
      smithy.CustomerType
        .fromString(customerTypeRaw)
        .getOrElse(in.decodeError(s"Unknown CustomerType: [$customerTypeRaw]"))
    }

    override def encodeValue(customerType: smithy.CustomerType, out: JsonWriter): Unit =
      out.writeVal(customerType.stringValue)

    override def nullValue: smithy.CustomerType = null
  }

  given JsonValueCodec[smithy.Language] = new JsonValueCodec[smithy.Language] {
    override def decodeValue(in: JsonReader, default: smithy.Language): smithy.Language = {
      val languageRaw = in.readString(null)
      smithy.Language
        .fromString(languageRaw)
        .getOrElse(in.decodeError(s"Unknown Language: [$languageRaw]"))
    }

    override def encodeValue(language: smithy.Language, out: JsonWriter): Unit =
      out.writeVal(language.stringValue)

    override def nullValue: smithy.Language = null
  }

  given JsonValueCodec[smithy.Currency] = new JsonValueCodec[smithy.Currency] {
    override def decodeValue(in: JsonReader, default: smithy.Currency): smithy.Currency = {
      val currencyRaw = in.readString(null)
      smithy.Currency
        .fromString(currencyRaw)
        .getOrElse(in.decodeError(s"Unknown Currency: [$currencyRaw]"))
    }

    override def encodeValue(currency: smithy.Currency, out: JsonWriter): Unit =
      out.writeVal(currency.stringValue)

    override def nullValue: smithy.Currency = null
  }

  given JsonValueCodec[smithy.CatalogueItemVariantUnit] = new JsonValueCodec[smithy.CatalogueItemVariantUnit] {
    override def decodeValue(
        in: JsonReader,
        default: smithy.CatalogueItemVariantUnit,
    ): smithy.CatalogueItemVariantUnit = {
      val catalogueItemVariantUnitRaw = in.readString(null)
      smithy.CatalogueItemVariantUnit
        .fromString(catalogueItemVariantUnitRaw)
        .getOrElse(in.decodeError(s"Unknown CatalogueItemVariantUnit: [$catalogueItemVariantUnitRaw]"))
    }

    override def encodeValue(catalogueItemVariantUnit: smithy.CatalogueItemVariantUnit, out: JsonWriter): Unit =
      out.writeVal(catalogueItemVariantUnit.stringValue)

    override def nullValue: smithy.CatalogueItemVariantUnit = null
  }

  given JsonValueCodec[smithy.CatalogueItemVariantUnitPerUnit] =
    new JsonValueCodec[smithy.CatalogueItemVariantUnitPerUnit] {
      override def decodeValue(
          in: JsonReader,
          default: smithy.CatalogueItemVariantUnitPerUnit,
      ): smithy.CatalogueItemVariantUnitPerUnit = {
        val catalogueItemVariantUnitPerUnitRaw = in.readString(null)
        smithy.CatalogueItemVariantUnitPerUnit
          .fromString(catalogueItemVariantUnitPerUnitRaw)
          .getOrElse(
            in.decodeError(s"Unknown CatalogueItemVariantUnitPerUnit: [$catalogueItemVariantUnitPerUnitRaw]")
          )
      }

      override def encodeValue(
          catalogueItemVariantUnitPerUnit: smithy.CatalogueItemVariantUnitPerUnit,
          out: JsonWriter,
      ): Unit =
        out.writeVal(catalogueItemVariantUnitPerUnit.stringValue)

      override def nullValue: smithy.CatalogueItemVariantUnitPerUnit = null
    }

  given JsonValueCodec[smithy.CatalogueItemVariantUnitUnitSize] =
    new JsonValueCodec[smithy.CatalogueItemVariantUnitUnitSize] {
      override def decodeValue(
          in: JsonReader,
          default: smithy.CatalogueItemVariantUnitUnitSize,
      ): smithy.CatalogueItemVariantUnitUnitSize = {
        val catalogueItemVariantUnitUnitSizeRaw = in.readString(null)
        smithy.CatalogueItemVariantUnitUnitSize
          .fromString(catalogueItemVariantUnitUnitSizeRaw)
          .getOrElse(
            in.decodeError(s"Unknown CatalogueItemVariantUnitUnitSize: [$catalogueItemVariantUnitUnitSizeRaw]")
          )
      }

      override def encodeValue(
          catalogueItemVariantUnitUnitSize: smithy.CatalogueItemVariantUnitUnitSize,
          out: JsonWriter,
      ): Unit =
        out.writeVal(catalogueItemVariantUnitUnitSize.stringValue)

      override def nullValue: smithy.CatalogueItemVariantUnitUnitSize = null
    }

  given JsonValueCodec[smithy.CatalogueItemStatus] = new JsonValueCodec[smithy.CatalogueItemStatus] {
    override def decodeValue(in: JsonReader, default: smithy.CatalogueItemStatus): smithy.CatalogueItemStatus = {
      val catalogueItemStatusRaw = in.readString(null)
      smithy.CatalogueItemStatus
        .fromString(catalogueItemStatusRaw)
        .getOrElse(in.decodeError(s"Unknown CatalogueItemStatus: [$catalogueItemStatusRaw]"))
    }

    override def encodeValue(catalogueItemStatus: smithy.CatalogueItemStatus, out: JsonWriter): Unit =
      out.writeVal(catalogueItemStatus.stringValue)

    override def nullValue: smithy.CatalogueItemStatus = null
  }

  given JsonValueCodec[smithy.CatalogueItemVariantStatus] = new JsonValueCodec[smithy.CatalogueItemVariantStatus] {
    override def decodeValue(
        in: JsonReader,
        default: smithy.CatalogueItemVariantStatus,
    ): smithy.CatalogueItemVariantStatus = {
      val catalogueItemVariantStatusRaw = in.readString(null)
      smithy.CatalogueItemVariantStatus
        .fromString(catalogueItemVariantStatusRaw)
        .getOrElse(in.decodeError(s"Unknown CatalogueItemVariantStatus: [$catalogueItemVariantStatusRaw]"))
    }

    override def encodeValue(
        catalogueItemVariantStatus: smithy.CatalogueItemVariantStatus,
        out: JsonWriter,
    ): Unit =
      out.writeVal(catalogueItemVariantStatus.stringValue)

    override def nullValue: smithy.CatalogueItemVariantStatus = null
  }

  inline given nullableJsonValueCodec[A]: JsonValueCodec[Nullable[A]] = {
    val optionJsonValueCodec =
      JsonCodecMaker.make[Option[A]](CodecMakerConfig.withTransientEmpty(false))

    nullableJsonValueCodec(optionJsonValueCodec)
  }

  private def nullableJsonValueCodec[A](
      optionJsonValueCodec: JsonValueCodec[Option[A]]
  ): JsonValueCodec[Nullable[A]] =
    new JsonValueCodec[Nullable[A]] {
      override def decodeValue(in: JsonReader, default: Nullable[A]): Nullable[A] =
        Nullable.fromOption(optionJsonValueCodec.decodeValue(in, None))

      override def encodeValue(nullable: Nullable[A], out: JsonWriter): Unit =
        optionJsonValueCodec.encodeValue(nullable.toOption, out)

      override def nullValue: Nullable[A] = Nullable.Null
    }

  given JsonValueCodec[smithy.CustomerBookIndividualPostRequest] =
    JsonCodecMaker.make[smithy.CustomerBookIndividualPostRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.CustomerBookBusinessPostRequest] =
    JsonCodecMaker.make[smithy.CustomerBookBusinessPostRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.CustomerBookBatchPostRequest] =
    JsonCodecMaker.make[smithy.CustomerBookBatchPostRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.CustomerBookBusinessPutRequest] =
    JsonCodecMaker.make[smithy.CustomerBookBusinessPutRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.CustomerBookIndividualPutRequest] =
    JsonCodecMaker.make[smithy.CustomerBookIndividualPutRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.OrganizationManagementOrganizationPutRequest] =
    JsonCodecMaker.make[smithy.OrganizationManagementOrganizationPutRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.OrganizationManagementOrganizationOwnerPutRequest] =
    JsonCodecMaker.make[smithy.OrganizationManagementOrganizationOwnerPutRequest]
  given JsonValueCodec[smithy.CustomerBookIndividualPostResponse] =
    JsonCodecMaker.make[smithy.CustomerBookIndividualPostResponse]
  given JsonValueCodec[smithy.CustomerBookBusinessPostResponse] =
    JsonCodecMaker.make[smithy.CustomerBookBusinessPostResponse]
  given JsonValueCodec[smithy.CustomerBookBatchPostResponse] =
    JsonCodecMaker.make[smithy.CustomerBookBatchPostResponse]
  given JsonValueCodec[smithy.CatalogueItemPostRequest] =
    JsonCodecMaker.make[smithy.CatalogueItemPostRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.CatalogueItemBatchPostRequest] =
    JsonCodecMaker.make[smithy.CatalogueItemBatchPostRequest](CodecMakerConfig.withTransientEmpty(false))
  given JsonValueCodec[smithy.CatalogueItemPutRequest] =
    JsonCodecMaker.make[smithy.CatalogueItemPutRequest](CodecMakerConfig.withTransientEmpty(false))

  given JsonValueCodec[smithy.CustomerBookIndividualGetResponse] =
    JsonCodecMaker.make[smithy.CustomerBookIndividualGetResponse]
  given JsonValueCodec[smithy.CustomerBookBusinessGetResponse] =
    JsonCodecMaker.make[smithy.CustomerBookBusinessGetResponse]
  given JsonValueCodec[smithy.CustomerBookSummaryGetResponse] =
    JsonCodecMaker.make[smithy.CustomerBookSummaryGetResponse]
  given JsonValueCodec[smithy.CustomerBookUniquenessGetResponse] =
    JsonCodecMaker.make[smithy.CustomerBookUniquenessGetResponse]
  given JsonValueCodec[smithy.CatalogueItemPostResponse]      = JsonCodecMaker.make[smithy.CatalogueItemPostResponse]
  given JsonValueCodec[smithy.CatalogueItemBatchPostResponse] =
    JsonCodecMaker.make[smithy.CatalogueItemBatchPostResponse]
  given JsonValueCodec[smithy.CatalogueItemGetResponse]        = JsonCodecMaker.make[smithy.CatalogueItemGetResponse]
  given JsonValueCodec[smithy.CatalogueItemSummaryGetResponse] =
    JsonCodecMaker.make[smithy.CatalogueItemSummaryGetResponse]
  given JsonValueCodec[smithy.CatalogueItemUniquenessGetResponse] =
    JsonCodecMaker.make[smithy.CatalogueItemUniquenessGetResponse]
  given JsonValueCodec[smithy.SignUpEmailPostResponse] = JsonCodecMaker.make[smithy.SignUpEmailPostResponse]
  given JsonValueCodec[smithy.OrganizationManagementOrganizationPostResponse] =
    JsonCodecMaker.make[smithy.OrganizationManagementOrganizationPostResponse]
  given JsonValueCodec[smithy.OrganizationManagementOrganizationGetResponse] =
    JsonCodecMaker.make[smithy.OrganizationManagementOrganizationGetResponse]
  given JsonValueCodec[smithy.OrganizationManagementOrganizationUniquenessGetResponse] =
    JsonCodecMaker.make[smithy.OrganizationManagementOrganizationUniquenessGetResponse]
  given JsonValueCodec[smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse] =
    JsonCodecMaker.make[smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse]
  given JsonValueCodec[smithy.TokenRefreshPostResponse]      = JsonCodecMaker.make[smithy.TokenRefreshPostResponse]
  given JsonValueCodec[smithy.ForgotPasswordPostResponse]    = JsonCodecMaker.make[smithy.ForgotPasswordPostResponse]
  given JsonValueCodec[smithy.SignUpVerifyEmailPostResponse] = JsonCodecMaker.make[smithy.SignUpVerifyEmailPostResponse]
  given JsonValueCodec[smithy.OnboardPasswordPostResponse]   = JsonCodecMaker.make[smithy.OnboardPasswordPostResponse]
  given JsonValueCodec[smithy.OnboardDetailsPostResponse]    = JsonCodecMaker.make[smithy.OnboardDetailsPostResponse]
  given JsonValueCodec[smithy.ForgotPasswordVerifyOTPPostResponse] =
    JsonCodecMaker.make[smithy.ForgotPasswordVerifyOTPPostResponse]
  given JsonValueCodec[smithy.OnboardVerifyPhoneNumberPostResponse] =
    JsonCodecMaker.make[smithy.OnboardVerifyPhoneNumberPostResponse]
  given JsonValueCodec[smithy.SignInPostResponse]                  = JsonCodecMaker.make[smithy.SignInPostResponse]
  given JsonValueCodec[smithy.OnboardVerifyPhoneNumberGetResponse] =
    JsonCodecMaker.make[smithy.OnboardVerifyPhoneNumberGetResponse]
  given JsonValueCodec[smithy.UserManagementUserGetResponse] =
    JsonCodecMaker.make[smithy.UserManagementUserGetResponse]
  given JsonValueCodec[smithy.UserManagementUserPhoneNumberPutResponse] =
    JsonCodecMaker.make[smithy.UserManagementUserPhoneNumberPutResponse]
  given JsonValueCodec[smithy.UserManagementUserArchivePutResponse] =
    JsonCodecMaker.make[smithy.UserManagementUserArchivePutResponse]
  given JsonValueCodec[smithy.UserManagementUserPasswordPutResponse] =
    JsonCodecMaker.make[smithy.UserManagementUserPasswordPutResponse]

  private def asJsonErrorUnit[E: JsonValueCodec]: ResponseAs[Either[E, Unit]] =
    asEither(asJsonAlways[E].map(_.fold(e => throw e, identity)), ignore)

  def liveness: Task[StatusCode] = basicRequest
    .get(healthUri.addPath("liveness"))
    .send(sttpBackend)
    .map(_.code)

  def readiness: Task[StatusCode] = basicRequest
    .get(healthUri.addPath("readiness"))
    .send(sttpBackend)
    .map(_.code)

  def signUpEmailPost[E: JsonValueCodec](
      signUpEmailPostRequest: smithy.SignUpEmailPostRequest
  ): Task[Response[Either[E, smithy.SignUpEmailPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("signup", "email"))
      .body(asJson(signUpEmailPostRequest))
      .response(asJsonEitherOrFail[E, smithy.SignUpEmailPostResponse])
      .send(sttpBackend)

  def signUpVerifyEmailPost[E: JsonValueCodec](
      verifyEmailRequest: smithy.SignUpVerifyEmailPostRequest
  ): Task[Response[Either[E, smithy.SignUpVerifyEmailPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("signup", "verify", "email"))
      .body(asJson(verifyEmailRequest))
      .response(asJsonEitherOrFail[E, smithy.SignUpVerifyEmailPostResponse])
      .send(sttpBackend)

  def onboardPasswordPost[E: JsonValueCodec](
      onboardPasswordPostRequest: smithy.OnboardPasswordPostRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.OnboardPasswordPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("onboard", "password"))
      .body(asJson(onboardPasswordPostRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OnboardPasswordPostResponse])
      .send(sttpBackend)

  def onboardDetailsPost[E: JsonValueCodec](
      onboardDetailsPostRequest: smithy.OnboardDetailsPostRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.OnboardDetailsPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("onboard", "details"))
      .body(asJson(onboardDetailsPostRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OnboardDetailsPostResponse])
      .send(sttpBackend)

  def onboardVerifyPhoneNumberPost[E: JsonValueCodec](
      onboardVerifyPhoneNumberPostRequest: smithy.OnboardVerifyPhoneNumberPostRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.OnboardVerifyPhoneNumberPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("onboard", "verify", "phone-number"))
      .body(asJson(onboardVerifyPhoneNumberPostRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OnboardVerifyPhoneNumberPostResponse])
      .send(sttpBackend)

  def onboardVerifyPhoneNumberGet[E: JsonValueCodec](
      accessTokenOpt: Option[AccessToken]
  ): Task[Response[Either[E, smithy.OnboardVerifyPhoneNumberGetResponse]]] =
    basicRequest
      .get(externalUri.addPath("onboard", "verify", "phone-number"))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OnboardVerifyPhoneNumberGetResponse])
      .send(sttpBackend)

  def signInPost[E: JsonValueCodec](
      email: Email,
      password: Password,
      addBasicAuth: Boolean = true,
  ): Task[Response[Either[E, smithy.SignInPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("signin"))
      .pipe(request => if (addBasicAuth) request.auth.basic(email.value, password.value) else request)
      .response(asJsonEitherOrFail[E, smithy.SignInPostResponse])
      .send(sttpBackend)

  def signInPostBearerAuth[E: JsonValueCodec](
      accessToken: AccessToken
  ): Task[Response[Either[E, smithy.SignInPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("signin"))
      .auth
      .bearer(accessToken.value)
      .response(asJsonEitherOrFail[E, smithy.SignInPostResponse])
      .send(sttpBackend)

  def forgotPasswordPost[E: JsonValueCodec](
      email: Email
  ): Task[Response[Either[E, smithy.ForgotPasswordPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("forgot", "password"))
      .body(asJson(smithy.ForgotPasswordPostRequest(email.value)))
      .response(asJsonEitherOrFail[E, smithy.ForgotPasswordPostResponse])
      .send(sttpBackend)

  def forgotPasswordVerifyOTPPost[E: JsonValueCodec](
      otpID: OtpID,
      otp: Otp,
  ): Task[Response[Either[E, smithy.ForgotPasswordVerifyOTPPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("forgot", "password", "verify-otp"))
      .body(asJson(smithy.ForgotPasswordVerifyOTPPostRequest(otpID.value, otp.value)))
      .response(asJsonEitherOrFail[E, smithy.ForgotPasswordVerifyOTPPostResponse])
      .send(sttpBackend)

  def forgotPasswordResetPost[E: JsonValueCodec](
      resetPasswordToken: ResetPasswordToken,
      password: Password,
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .post(externalUri.addPath("forgot", "password", "reset"))
      .body(asJson(smithy.ForgotPasswordResetPostRequest(resetPasswordToken.value, password.value)))
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def tokenRefreshPost[E: JsonValueCodec](
      refreshToken: RefreshToken
  ): Task[Response[Either[E, smithy.TokenRefreshPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("token", "refresh"))
      .body(asJson(smithy.TokenRefreshPostRequest(refreshToken.value)))
      .response(asJsonEitherOrFail[E, smithy.TokenRefreshPostResponse])
      .send(sttpBackend)

  def organizationManagementOrganizationPost[E: JsonValueCodec](
      organizationManagementOrganizationPostRequest: smithy.OrganizationManagementOrganizationPostRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.OrganizationManagementOrganizationPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("organization-management", "organization"))
      .body(asJson(organizationManagementOrganizationPostRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OrganizationManagementOrganizationPostResponse])
      .send(sttpBackend)

  def organizationManagementOrganizationGet[E: JsonValueCodec](
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.OrganizationManagementOrganizationGetResponse]]] =
    basicRequest
      .get(externalUri.addPath("organization-management", "organization"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OrganizationManagementOrganizationGetResponse])
      .send(sttpBackend)

  def organizationManagementOrganizationPut[E: JsonValueCodec](
      organizationManagementOrganizationPutRequest: smithy.OrganizationManagementOrganizationPutRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("organization-management", "organization"))
      .body(asJson(organizationManagementOrganizationPutRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def organizationManagementOrganizationUniquenessGet[E: JsonValueCodec](
      slugOpt: Option[String],
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.OrganizationManagementOrganizationUniquenessGetResponse]]] = {
    val organizationUniquenessUri = slugOpt.fold(
      externalUri.addPath("organization-management", "organization", "uniqueness")
    )(slug => externalUri.addPath("organization-management", "organization", "uniqueness").addParam("slug", slug))

    basicRequest
      .get(organizationUniquenessUri)
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OrganizationManagementOrganizationUniquenessGetResponse])
      .send(sttpBackend)
  }

  def organizationManagementPublicOrganizationUniquenessGet[E: JsonValueCodec](
      slugOpt: Option[String],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse]]] = {
    val publicOrganizationUniquenessUri = slugOpt.fold(
      externalUri.addPath("organization-management", "public", "organization", "uniqueness")
    )(slug =>
      externalUri.addPath("organization-management", "public", "organization", "uniqueness").addParam("slug", slug)
    )

    basicRequest
      .get(publicOrganizationUniquenessUri)
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse])
      .send(sttpBackend)
  }

  def organizationManagementOrganizationOwnerPut[E: JsonValueCodec](
      organizationManagementOrganizationOwnerPutRequest: smithy.OrganizationManagementOrganizationOwnerPutRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("organization-management", "organization", "owner"))
      .body(asJson(organizationManagementOrganizationOwnerPutRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def organizationManagementOrganizationUserLeavePut[E: JsonValueCodec](
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("organization-management", "organization", "user", "leave"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def organizationManagementOrganizationArchivePut[E: JsonValueCodec](
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("organization-management", "organization", "archive"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def organizationManagementFileUploadImageLogoPost[E: JsonValueCodec](
      organizationIDOpt: Option[OrganizationID],
      organizationLogoImageOriginalFileNameOpt: Option[ImageOriginalFileName],
      imageBytes: Chunk[Byte],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .post(externalUri.addPath("organization-management", "file", "upload", "image", "logo"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        organizationLogoImageOriginalFileNameOpt.fold(request)(organizationLogoImageOriginalFileName =>
          request.header(FileNameHeader, organizationLogoImageOriginalFileName.value)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .body(imageBytes.toArray)
      .contentType(MediaType.ApplicationOctetStream)
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def catalogueFileUploadImageItemPost[E: JsonValueCodec](
      organizationIDOpt: Option[OrganizationID],
      catalogueItemIDOpt: Option[CatalogueItemID],
      catalogueItemImageOriginalFileNameOpt: Option[ImageOriginalFileName],
      imageBytes: Chunk[Byte],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .post(externalUri.addPath("catalogue", "file", "upload", "image", "item"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        catalogueItemIDOpt.fold(request)(catalogueItemID =>
          request.header(CatalogueItemIDHeader, catalogueItemID.value.toString)
        )
      )
      .pipe(request =>
        catalogueItemImageOriginalFileNameOpt.fold(request)(catalogueItemImageOriginalFileName =>
          request.header(FileNameHeader, catalogueItemImageOriginalFileName.value)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .body(imageBytes.toArray)
      .contentType(MediaType.ApplicationOctetStream)
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def catalogueFileAiExtractPost[E: JsonValueCodec](
      organizationIDOpt: Option[OrganizationID],
      catalogueFileExtractFileNameOpt: Option[CatalogueFileExtractFileName],
      catalogueFileExtractFileBytes: Chunk[Byte],
      accessTokenOpt: Option[AccessToken],
      catalogueFileProcessingMessageOpt: Option[String],
  ): Task[Response[Either[E, CatalogueFileAiExtractPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("catalogue", "file", "ai", "extract"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        catalogueFileExtractFileNameOpt.fold(request)(catalogueFileExtractFileName =>
          request.header(FileNameHeader, catalogueFileExtractFileName.value)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .pipe(request =>
        catalogueFileProcessingMessageOpt.fold(request)(catalogueFileProcessingMessage =>
          request.header(ProcessingMessageHeader, catalogueFileProcessingMessage)
        )
      )
      .body(catalogueFileExtractFileBytes.toArray)
      .contentType(MediaType.ApplicationOctetStream)
      .response(asJsonEitherOrFail[E, CatalogueFileAiExtractPostResponse])
      .send(sttpBackend)

  def customerBookFileAiExtractPost[E: JsonValueCodec](
      organizationIDOpt: Option[OrganizationID],
      customerBookFileExtractFileNameOpt: Option[CustomerBookFileExtractFileName],
      customerBookFileExtractFileBytes: Chunk[Byte],
      accessTokenOpt: Option[AccessToken],
      customerBookFileProcessingMessageOpt: Option[String],
  ): Task[Response[Either[E, CustomerBookFileAiExtractPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("customer-book", "file", "ai", "extract"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        customerBookFileExtractFileNameOpt.fold(request)(customerBookFileExtractFileName =>
          request.header(FileNameHeader, customerBookFileExtractFileName.value)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .pipe(request =>
        customerBookFileProcessingMessageOpt.fold(request)(customerBookFileProcessingMessage =>
          request.header(ProcessingMessageHeader, customerBookFileProcessingMessage)
        )
      )
      .body(customerBookFileExtractFileBytes.toArray)
      .contentType(MediaType.ApplicationOctetStream)
      .response(asJsonEitherOrFail[E, CustomerBookFileAiExtractPostResponse])
      .send(sttpBackend)

  def customerBookIndividualPost[E: JsonValueCodec](
      customerBookIndividualPostRequest: smithy.CustomerBookIndividualPostRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CustomerBookIndividualPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("customer-book", "individual"))
      .body(asJson(customerBookIndividualPostRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CustomerBookIndividualPostResponse])
      .send(sttpBackend)

  def catalogueItemPost[E: JsonValueCodec](
      catalogueItemPostRequest: smithy.CatalogueItemPostRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CatalogueItemPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("catalogue", "item"))
      .body(asJson(catalogueItemPostRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CatalogueItemPostResponse])
      .send(sttpBackend)

  def catalogueItemBatchPost[E: JsonValueCodec](
      catalogueItemBatchPostRequest: smithy.CatalogueItemBatchPostRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CatalogueItemBatchPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("catalogue", "item", "batch"))
      .body(asJson(catalogueItemBatchPostRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CatalogueItemBatchPostResponse])
      .send(sttpBackend)

  def catalogueItemPut[E: JsonValueCodec](
      catalogueItemPutRequest: smithy.CatalogueItemPutRequest,
      catalogueItemID: CatalogueItemID,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("catalogue", "item", catalogueItemID.value.toString))
      .body(asJson(catalogueItemPutRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def catalogueItemArchivePut[E: JsonValueCodec](
      catalogueItemID: CatalogueItemID,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("catalogue", "item", catalogueItemID.value.toString, "archive"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def catalogueItemVariantArchivePut[E: JsonValueCodec](
      catalogueItemID: CatalogueItemID,
      catalogueItemVariantID: CatalogueItemVariantID,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(
        externalUri.addPath(
          "catalogue",
          "item",
          catalogueItemID.value.toString,
          "variant",
          catalogueItemVariantID.value.toString,
          "archive",
        )
      )
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def catalogueItemGet[E: JsonValueCodec](
      catalogueItemID: CatalogueItemID,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CatalogueItemGetResponse]]] =
    basicRequest
      .get(externalUri.addPath("catalogue", "item", catalogueItemID.value.toString))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CatalogueItemGetResponse])
      .send(sttpBackend)

  def catalogueItemSummaryGet[E: JsonValueCodec](
      catalogueItemIDs: List[CatalogueItemID],
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CatalogueItemSummaryGetResponse]]] = {
    val catalogueItemSummaryUri = catalogueItemIDs.foldLeft(externalUri.addPath("catalogue", "item", "summary")) {
      (uri, catalogueItemID) => uri.addParam("catalogueItemIDs", catalogueItemID.value.toString)
    }

    basicRequest
      .get(catalogueItemSummaryUri)
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CatalogueItemSummaryGetResponse])
      .send(sttpBackend)
  }

  def catalogueItemUniquenessGet[E: JsonValueCodec](
      nameOpt: Option[String],
      skuOpt: Option[String],
      labelOpt: Option[String],
      catalogueItemIDOpt: Option[CatalogueItemID],
      catalogueItemVariantIDOpt: Option[CatalogueItemVariantID],
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CatalogueItemUniquenessGetResponse]]] = {
    val catalogueItemUniquenessUriWithName = nameOpt.fold(
      externalUri.addPath("catalogue", "item", "uniqueness")
    )(name => externalUri.addPath("catalogue", "item", "uniqueness").addParam("name", name))
    val catalogueItemUniquenessUriWithSku =
      skuOpt.fold(catalogueItemUniquenessUriWithName)(sku => catalogueItemUniquenessUriWithName.addParam("sku", sku))
    val catalogueItemUniquenessUriWithLabel = labelOpt.fold(catalogueItemUniquenessUriWithSku)(label =>
      catalogueItemUniquenessUriWithSku.addParam("label", label)
    )
    val catalogueItemUniquenessUriWithItemID = catalogueItemIDOpt.fold(catalogueItemUniquenessUriWithLabel)(
      catalogueItemID => catalogueItemUniquenessUriWithLabel.addParam("catalogueItemID", catalogueItemID.value.toString)
    )
    val catalogueItemUniquenessUri =
      catalogueItemVariantIDOpt.fold(catalogueItemUniquenessUriWithItemID)(catalogueItemVariantID =>
        catalogueItemUniquenessUriWithItemID.addParam("catalogueItemVariantID", catalogueItemVariantID.value.toString)
      )

    basicRequest
      .get(catalogueItemUniquenessUri)
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CatalogueItemUniquenessGetResponse])
      .send(sttpBackend)
  }

  def customerBookBusinessPost[E: JsonValueCodec](
      customerBookBusinessPostRequest: smithy.CustomerBookBusinessPostRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CustomerBookBusinessPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("customer-book", "business"))
      .body(asJson(customerBookBusinessPostRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CustomerBookBusinessPostResponse])
      .send(sttpBackend)

  def customerBookBatchPost[E: JsonValueCodec](
      customerBookBatchPostRequest: smithy.CustomerBookBatchPostRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CustomerBookBatchPostResponse]]] =
    basicRequest
      .post(externalUri.addPath("customer-book", "batch"))
      .body(asJson(customerBookBatchPostRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CustomerBookBatchPostResponse])
      .send(sttpBackend)

  def customerBookIndividualPut[E: JsonValueCodec](
      customerID: CustomerID,
      customerBookIndividualPutRequest: smithy.CustomerBookIndividualPutRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("customer-book", "individual", customerID.value.toString))
      .body(asJson(customerBookIndividualPutRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def customerBookBusinessPut[E: JsonValueCodec](
      customerID: CustomerID,
      customerBookBusinessPutRequest: smithy.CustomerBookBusinessPutRequest,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("customer-book", "business", customerID.value.toString))
      .body(asJson(customerBookBusinessPutRequest))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def customerBookArchivePut[E: JsonValueCodec](
      customerID: CustomerID,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("customer-book", customerID.value.toString, "archive"))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def customerBookIndividualGet[E: JsonValueCodec](
      customerID: CustomerID,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CustomerBookIndividualGetResponse]]] =
    basicRequest
      .get(externalUri.addPath("customer-book", "individual", customerID.value.toString))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CustomerBookIndividualGetResponse])
      .send(sttpBackend)

  def customerBookBusinessGet[E: JsonValueCodec](
      customerID: CustomerID,
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CustomerBookBusinessGetResponse]]] =
    basicRequest
      .get(externalUri.addPath("customer-book", "business", customerID.value.toString))
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CustomerBookBusinessGetResponse])
      .send(sttpBackend)

  def customerBookUniquenessGet[E: JsonValueCodec](
      nameOpt: Option[String],
      customerTypeOpt: Option[smithy.CustomerType],
      customerIDOpt: Option[CustomerID],
      businessContactFullNameOpt: Option[String],
      customerBusinessContactIDOpt: Option[CustomerBusinessContactID],
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CustomerBookUniquenessGetResponse]]] = {
    val customerBookUniquenessUriWithName = nameOpt.fold(
      externalUri.addPath("customer-book", "uniqueness")
    )(name => externalUri.addPath("customer-book", "uniqueness").addParam("name", name))
    val customerBookUniquenessUriWithType = customerTypeOpt.fold(customerBookUniquenessUriWithName)(customerType =>
      customerBookUniquenessUriWithName.addParam("customerType", customerType.stringValue)
    )
    val customerBookUniquenessUriWithCustomerID = customerIDOpt.fold(customerBookUniquenessUriWithType)(customerID =>
      customerBookUniquenessUriWithType.addParam("customerID", customerID.value.toString)
    )
    val customerBookUniquenessUriWithBusinessContactFullName =
      businessContactFullNameOpt.fold(customerBookUniquenessUriWithCustomerID)(businessContactFullName =>
        customerBookUniquenessUriWithCustomerID.addParam("businessContactFullName", businessContactFullName)
      )
    val customerBookUniquenessUri =
      customerBusinessContactIDOpt.fold(customerBookUniquenessUriWithBusinessContactFullName)(
        customerBusinessContactID =>
          customerBookUniquenessUriWithBusinessContactFullName
            .addParam("customerBusinessContactID", customerBusinessContactID.value.toString)
      )

    basicRequest
      .get(customerBookUniquenessUri)
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CustomerBookUniquenessGetResponse])
      .send(sttpBackend)
  }

  def customerBookSummaryGet[E: JsonValueCodec](
      customerIDs: List[CustomerID],
      organizationIDOpt: Option[OrganizationID],
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.CustomerBookSummaryGetResponse]]] = {
    val customerSummaryUri = customerIDs.foldLeft(externalUri.addPath("customer-book", "summary")) { (uri, customerID) =>
      uri.addParam("customerIDs", customerID.value.toString)
    }

    basicRequest
      .get(customerSummaryUri)
      .pipe(request =>
        organizationIDOpt.fold(request)(organizationID =>
          request.header(OrganizationIDHeader, organizationID.value.toString)
        )
      )
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.CustomerBookSummaryGetResponse])
      .send(sttpBackend)
  }

  def userManagementUserGet[E: JsonValueCodec](
      accessTokenOpt: Option[AccessToken]
  ): Task[Response[Either[E, smithy.UserManagementUserGetResponse]]] =
    basicRequest
      .get(externalUri.addPath("user-management", "user"))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.UserManagementUserGetResponse])
      .send(sttpBackend)

  def userManagementUserPut[E: JsonValueCodec](
      userManagementUserPutRequest: smithy.UserManagementUserPutRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("user-management", "user"))
      .body(asJson(userManagementUserPutRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def userManagementUserPhoneNumberPut[E: JsonValueCodec](
      userManagementUserPhoneNumberPutRequest: smithy.UserManagementUserPhoneNumberPutRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.UserManagementUserPhoneNumberPutResponse]]] =
    basicRequest
      .put(externalUri.addPath("user-management", "user", "phone-number"))
      .body(asJson(userManagementUserPhoneNumberPutRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.UserManagementUserPhoneNumberPutResponse])
      .send(sttpBackend)

  def userManagementUserPhoneNumberVerifyPut[E: JsonValueCodec](
      userManagementUserPhoneNumberVerifyPutRequest: smithy.UserManagementUserPhoneNumberVerifyPutRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("user-management", "user", "phone-number", "verify"))
      .body(asJson(userManagementUserPhoneNumberVerifyPutRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def userManagementUserArchivePut[E: JsonValueCodec](
      accessTokenOpt: Option[AccessToken]
  ): Task[Response[Either[E, smithy.UserManagementUserArchivePutResponse]]] =
    basicRequest
      .put(externalUri.addPath("user-management", "user", "archive"))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.UserManagementUserArchivePutResponse])
      .send(sttpBackend)

  def userManagementUserArchiveVerifyPut[E: JsonValueCodec](
      userManagementUserArchiveVerifyPutRequest: smithy.UserManagementUserArchiveVerifyPutRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("user-management", "user", "archive", "verify"))
      .body(asJson(userManagementUserArchiveVerifyPutRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def userManagementUserSignOutPut[E: JsonValueCodec](
      accessTokenOpt: Option[AccessToken]
  ): Task[Response[Either[E, Unit]]] =
    basicRequest
      .put(externalUri.addPath("user-management", "user", "sign-out"))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonErrorUnit[E])
      .send(sttpBackend)

  def userManagementUserPasswordPut[E: JsonValueCodec](
      userManagementUserPasswordPutRequest: smithy.UserManagementUserPasswordPutRequest,
      accessTokenOpt: Option[AccessToken],
  ): Task[Response[Either[E, smithy.UserManagementUserPasswordPutResponse]]] =
    basicRequest
      .put(externalUri.addPath("user-management", "user", "password"))
      .body(asJson(userManagementUserPasswordPutRequest))
      .pipe(request =>
        accessTokenOpt.fold(request)(accessToken =>
          request.header(HeaderNames.Authorization, s"Bearer ${accessToken.value}")
        )
      )
      .response(asJsonEitherOrFail[E, smithy.UserManagementUserPasswordPutResponse])
      .send(sttpBackend)
}

object GatewayClient {

  given JsonValueCodec[smithy.ValidationError]     = JsonCodecMaker.make[smithy.ValidationError]
  given JsonValueCodec[smithy.BadRequest]          = JsonCodecMaker.make[smithy.BadRequest]
  given JsonValueCodec[smithy.Unauthorized]        = JsonCodecMaker.make[smithy.Unauthorized]
  given JsonValueCodec[smithy.UnauthorizedOtp]     = JsonCodecMaker.make[smithy.UnauthorizedOtp]
  given JsonValueCodec[smithy.Forbidden]           = JsonCodecMaker.make[smithy.Forbidden]
  given JsonValueCodec[smithy.Conflict]            = JsonCodecMaker.make[smithy.Conflict]
  given JsonValueCodec[smithy.TooManyRequests]     = JsonCodecMaker.make[smithy.TooManyRequests]
  given JsonValueCodec[smithy.InternalServerError] = JsonCodecMaker.make[smithy.InternalServerError]

  // Remove stupid warning that can't execute bin/sh in distroless images
  lazy val ServiceName     = "gateway"
  lazy val ExternalPort    = 8080
  lazy val InternalPort    = 8081
  lazy val HealthPort      = 8082
  lazy val ExposedServices = Set(
    ExposedService(ServiceName, ExternalPort),
    ExposedService(ServiceName, InternalPort),
    ExposedService(
      ServiceName,
      HealthPort,
      Wait
        .forHttp("/readiness")
        .forPort(HealthPort)
        .forStatusCode(204)
        .withStartupTimeout(java.time.Duration.ofMinutes(1)),
    ),
  )

  given Network[Task] = Network.forAsync[Task]

  case class GatewayClientConfig(externalUri: Uri, internalUri: Uri, healthUri: Uri, token: String) {

    /** @param containers
      *   Option[DockerComposeContainer] * If provided resolves host and port with testcontainers
      * @param serviceName
      *   String container name
      * @param externalPort
      *   Int container service external port
      * @param internalPort
      *   Int container service internal port
      * @return
      *   GatewayApiClientConfig
      */
    def adjust(
        containers: Option[DockerComposeContainer],
        serviceName: String = ServiceName,
        externalPort: Int = ExternalPort,
        internalPort: Int = InternalPort,
    ): GatewayClientConfig = containers match {
      case Some(containers) =>
        GatewayClientConfig.from(
          containers,
          serviceName,
          externalPort,
          internalPort,
        )
      case None => this
    }
  }

  object GatewayClientConfig {

    /** @param containers
      *   DockerComposeContainer * Resolves host and port with testcontainers
      * @param serviceName
      *   String container name
      * @param externalPort
      *   Int container service external port
      * @param internalPort
      *   Int container service internal port
      * @param healthPort
      *   Int container health port
      * @return
      *   GatewayApiClientConfig
      */
    def from(
        containers: DockerComposeContainer,
        serviceName: String = ServiceName,
        externalPort: Int = ExternalPort,
        internalPort: Int = InternalPort,
        healthPort: Int = HealthPort,
        token: String = "valid-token",
    ): GatewayClientConfig = {
      val adjustedHost         = containers.getServiceHost(serviceName, externalPort)
      val adjustedExternalPort = containers.getServicePort(serviceName, externalPort)
      val adjustedInternalPort = containers.getServicePort(serviceName, internalPort)
      val adjustedHealthPort   = containers.getServicePort(serviceName, healthPort)

      GatewayClientConfig(
        Uri.unsafeApply(adjustedHost, adjustedExternalPort),
        Uri.unsafeApply(adjustedHost, adjustedInternalPort),
        Uri.unsafeApply(adjustedHost, adjustedHealthPort),
        token,
      )
    }
  }

  val live = ZLayer.fromFunction(GatewayClient.apply)
}
