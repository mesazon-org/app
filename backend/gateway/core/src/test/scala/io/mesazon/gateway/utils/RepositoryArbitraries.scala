package io.mesazon.gateway.utils

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.CatalogueRepository.*
import io.mesazon.gateway.repository.CustomerBookRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.testkit.base.*
import org.scalacheck.*
import zio.NonEmptyChunk

trait RepositoryArbitraries
    extends GatewayArbitraries,
      OrganizationManagementDomainArbitraries,
      CustomerBookDomainArbitraries,
      CatalogueDomainArbitraries,
      IronRefinedTypeArbitraries {

  given arbUserDetailsRow: Arbitrary[UserDetailsRow] =
    Arbitrary(Gen.resultOf(UserDetailsRow.apply).map(_.copy(isArchived = false)))

  given arbWahaUserRow: Arbitrary[WahaUserRow] = Arbitrary(Gen.resultOf(WahaUserRow.apply))

  given arbWahaUserActivityRow: Arbitrary[WahaUserActivityRow] = Arbitrary(Gen.resultOf(WahaUserActivityRow.apply))

  given arbWahaUserMessageRow: Arbitrary[WahaUserMessageRow] = Arbitrary(Gen.resultOf(WahaUserMessageRow.apply))

  given arbUserOtpRow: Arbitrary[UserOtpRow] = Arbitrary(
    for {
      otpID       <- Arbitrary.arbitrary[OtpID]
      userID      <- Arbitrary.arbitrary[UserID]
      otp         <- Arbitrary.arbitrary[Otp]
      otpType     <- Arbitrary.arbitrary[OtpType]
      email       <- Arbitrary.arbitrary[Email]
      phoneNumber <- Arbitrary.arbitrary[PhoneNumber]
      createdAt   <- Arbitrary.arbitrary[CreatedAt]
      updatedAt   <- Arbitrary.arbitrary[UpdatedAt]
      expiresAt   <- Arbitrary.arbitrary[ExpiresAt]
    } yield UserOtpRow(
      otpID = otpID,
      userID = userID,
      otp = otp,
      otpType = otpType,
      data = otpType match {
        case OtpType.EmailVerification  => Some(UserOtpData.EmailVerification(email))
        case OtpType.ForgotPassword     => Some(UserOtpData.ForgotPassword(email))
        case OtpType.PhoneNumberChange  => Some(UserOtpData.PhoneNumberChange(phoneNumber))
        case OtpType.PhoneNumberOnboard => Some(UserOtpData.PhoneNumberOnboard(phoneNumber))
        case _                          => None
      },
      createdAt = createdAt,
      updatedAt = updatedAt,
      expiresAt = expiresAt,
    )
  )

  given arbUserTokenRow: Arbitrary[UserTokenRow] = Arbitrary(Gen.resultOf(UserTokenRow.apply))

  given arbUserCredentialsRow: Arbitrary[UserCredentialsRow] = Arbitrary(Gen.resultOf(UserCredentialsRow.apply))

  given arbUserActionAttemptRow: Arbitrary[UserActionAttemptRow] = Arbitrary(Gen.resultOf(UserActionAttemptRow.apply))

  given arbOrganizationDetailsRow: Arbitrary[OrganizationDetailsRow] =
    Arbitrary(Gen.resultOf(OrganizationDetailsRow.apply).map(_.copy(isArchived = false)))

  given arbOrganizationUserRow: Arbitrary[OrganizationUserRow] = Arbitrary(
    Gen.resultOf(OrganizationUserRow.apply).map(_.copy(isArchived = false))
  )

  given arbOrganizationAndUserDetailsRow: Arbitrary[OrganizationAndUserDetailsRow] =
    Arbitrary(Gen.resultOf(OrganizationAndUserDetailsRow.apply))

  given arbCatalogueItemRow: Arbitrary[CatalogueItemRow] = Arbitrary(Gen.resultOf(CatalogueItemRow.apply))

  given arbCatalogueItemVariantRow: Arbitrary[CatalogueItemVariantRow] =
    Arbitrary(Gen.resultOf(CatalogueItemVariantRow.apply))

  given arbCatalogueItemVariantRows: Arbitrary[NonEmptyChunk[CatalogueItemVariantRow]] = Arbitrary(
    for {
      catalogueItemVariantRowHead  <- Arbitrary.arbitrary[CatalogueItemVariantRow]
      catalogueItemVariantRowsTail <- Gen
        .choose(0, 9)
        .flatMap(size => Gen.listOfN(size, Arbitrary.arbitrary[CatalogueItemVariantRow]))
    } yield NonEmptyChunk.fromIterable(catalogueItemVariantRowHead, catalogueItemVariantRowsTail)
  )

  given arbCatalogueItemWithVariantsRow: Arbitrary[CatalogueItemWithVariantsRow] =
    Arbitrary(Gen.resultOf(CatalogueItemWithVariantsRow.apply))

  given arbCatalogueItemVariantSummaryRow: Arbitrary[CatalogueItemVariantSummaryRow] =
    Arbitrary(Gen.resultOf(CatalogueItemVariantSummaryRow.apply))

  given arbCatalogueItemVariantSummaryRows: Arbitrary[NonEmptyChunk[CatalogueItemVariantSummaryRow]] = Arbitrary(
    for {
      catalogueItemVariantSummaryRowHead  <- Arbitrary.arbitrary[CatalogueItemVariantSummaryRow]
      catalogueItemVariantSummaryRowsTail <- Gen
        .choose(0, 9)
        .flatMap(size => Gen.listOfN(size, Arbitrary.arbitrary[CatalogueItemVariantSummaryRow]))
    } yield NonEmptyChunk.fromIterable(catalogueItemVariantSummaryRowHead, catalogueItemVariantSummaryRowsTail)
  )

  given arbCatalogueItemSummaryRow: Arbitrary[CatalogueItemSummaryRow] =
    Arbitrary(Gen.resultOf(CatalogueItemSummaryRow.apply))

  given arbCatalogueItemVariantInsertInput: Arbitrary[CatalogueItemVariantInsertInput] =
    Arbitrary(Gen.resultOf(CatalogueItemVariantInsertInput.apply))

  given arbCatalogueItemVariantInsertInputs: Arbitrary[NonEmptyChunk[CatalogueItemVariantInsertInput]] = Arbitrary(
    for {
      catalogueItemVariantInsertInputHead  <- Arbitrary.arbitrary[CatalogueItemVariantInsertInput]
      catalogueItemVariantInsertInputsTail <- Gen
        .choose(0, 9)
        .flatMap(size => Gen.listOfN(size, Arbitrary.arbitrary[CatalogueItemVariantInsertInput]))
    } yield NonEmptyChunk.fromIterable(catalogueItemVariantInsertInputHead, catalogueItemVariantInsertInputsTail)
  )

  given arbCatalogueItemInsertInput: Arbitrary[CatalogueItemInsertInput] =
    Arbitrary(Gen.resultOf(CatalogueItemInsertInput.apply))

  given arbCatalogueItemInsertInputs: Arbitrary[List[CatalogueItemInsertInput]] = Arbitrary(
    Gen
      .choose(0, 10)
      .flatMap(size => Gen.listOfN(size, Arbitrary.arbitrary[CatalogueItemInsertInput]))
  )

  given arbCatalogueItemVariantUpdateInput: Arbitrary[CatalogueItemVariantUpdateInput] =
    Arbitrary(Gen.resultOf(CatalogueItemVariantUpdateInput.apply))

  given arbCustomerEmailEntryInput: Arbitrary[CustomerEmailEntryInput] = Arbitrary(
    Gen.resultOf(CustomerEmailEntryInput.apply)
  )

  given arbCustomerPhoneNumberEntryInput: Arbitrary[CustomerPhoneNumberEntryInput] = Arbitrary(
    Gen.resultOf(CustomerPhoneNumberEntryInput.apply)
  )

  given arbCustomerEmailEntryInputs: Arbitrary[List[CustomerEmailEntryInput]] = Arbitrary(
    genEntriesWithSingleDefault(
      arbCustomerEmailEntryInput.arbitrary.map(_.copy(isDefault = false))
    )(_.copy(isDefault = true))
  )

  given arbCustomerPhoneNumberEntryInputs: Arbitrary[List[CustomerPhoneNumberEntryInput]] = Arbitrary(
    genEntriesWithSingleDefault(
      arbCustomerPhoneNumberEntryInput.arbitrary.map(_.copy(isDefault = false))
    )(_.copy(isDefault = true))
  )

  given arbCustomerIndividualDetailsRow: Arbitrary[CustomerIndividualDetailsRow] =
    Arbitrary(Gen.resultOf(CustomerIndividualDetailsRow.apply))

  given arbCustomerBusinessDetailsRow: Arbitrary[CustomerBusinessDetailsRow] =
    Arbitrary(Gen.resultOf(CustomerBusinessDetailsRow.apply))

  given arbCustomerBusinessContactRow: Arbitrary[CustomerBusinessContactRow] =
    Arbitrary(Gen.resultOf(CustomerBusinessContactRow.apply))

  given arbCustomerSummaryRow: Arbitrary[CustomerSummaryRow] = Arbitrary(Gen.resultOf(CustomerSummaryRow.apply))

  given arbCustomerBusinessContactInput: Arbitrary[CustomerBusinessContactInput] =
    Arbitrary(Gen.resultOf(CustomerBusinessContactInput.apply))

  given arbCustomerBusinessContactUpdateInput: Arbitrary[CustomerBusinessContactUpdateInput] =
    Arbitrary(Gen.resultOf(CustomerBusinessContactUpdateInput.apply))

  given arbCustomerIndividualInsertInput: Arbitrary[CustomerIndividualInsertInput] =
    Arbitrary(Gen.resultOf(CustomerIndividualInsertInput.apply))

  given arbCustomerBusinessInsertInput: Arbitrary[CustomerBusinessInsertInput] =
    Arbitrary(Gen.resultOf(CustomerBusinessInsertInput.apply))
}
