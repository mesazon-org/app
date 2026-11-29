package io.mesazon.testkit.base

import io.mesazon.domain.gateway.*
import org.scalacheck.*

trait OrganizationManagementDomainArbitraries extends GatewayArbitraries {

  given arbOrganizationStage: Arbitrary[OrganizationStage] = Arbitrary(Gen.oneOf(OrganizationStage.values.toIndexedSeq))

  given arbOrganizationUserRole: Arbitrary[OrganizationUserRole] = Arbitrary(
    Gen.oneOf(OrganizationUserRole.values.toIndexedSeq)
  )

  given arbOrganizationEmailEntry: Arbitrary[OrganizationEmailEntry] = Arbitrary(
    Gen.resultOf(OrganizationEmailEntry.apply)
  )

  given arbOrganizationPhoneNumberEntry: Arbitrary[OrganizationPhoneNumberEntry] = Arbitrary(
    Gen.resultOf(OrganizationPhoneNumberEntry.apply)
  )

  // A non-empty list must mark exactly one entry as default, so generate non-default entries and promote one at random.
  given arbOrganizationEmailEntries: Arbitrary[List[OrganizationEmailEntry]] = Arbitrary(
    genEntriesWithSingleDefault(
      Arbitrary.arbitrary[OrganizationEmailEntry].map(_.copy(isDefault = false))
    )(_.copy(isDefault = true))
  )

  given arbOrganizationPhoneNumberEntries: Arbitrary[List[OrganizationPhoneNumberEntry]] = Arbitrary(
    genEntriesWithSingleDefault(
      Arbitrary.arbitrary[OrganizationPhoneNumberEntry].map(_.copy(isDefault = false))
    )(_.copy(isDefault = true))
  )

  given arbOrganizationAddressEntries: Arbitrary[List[OrganizationAddressEntry]] = Arbitrary(
    genAddressEntriesAllowedCombination.map(_.map(OrganizationAddressEntry(_)))
  )

  given arbOrganizationManagementOrganizationPostRequest: Arbitrary[OrganizationManagementOrganizationPostRequest] =
    Arbitrary(
      Gen.resultOf(OrganizationManagementOrganizationPostRequest.apply)
    )

  given arbOrganizationUserUpdate: Arbitrary[OrganizationUserUpdate] = Arbitrary(
    for {
      userID   <- Arbitrary.arbitrary[UserID]
      userRole <- Gen.oneOf(OrganizationUserRole.values.filterNot(_ == OrganizationUserRole.Owner).toIndexedSeq)
    } yield OrganizationUserUpdate(userID, userRole)
  )

  given arbOrganizationManagementOrganizationPutRequest: Arbitrary[OrganizationManagementOrganizationPutRequest] =
    Arbitrary(
      for {
        organizationManagementOrganizationPutRequest <- Gen.resultOf(OrganizationManagementOrganizationPutRequest.apply)
        organizationUserUpdatesSize                  <- Gen.choose(0, 10)
        organizationUserUpdates                      <- Gen
          .listOfN(organizationUserUpdatesSize, Arbitrary.arbitrary[OrganizationUserUpdate])
        userIDsArchiveSize <- Gen.choose(0, 10)
        userIDsArchive     <- Gen.listOfN(userIDsArchiveSize, Arbitrary.arbitrary[UserID])
      } yield organizationManagementOrganizationPutRequest.copy(
        usersUpdate = organizationUserUpdates.distinctBy(_.userID),
        usersArchive = userIDsArchive.distinct,
      )
    )

  given arbOrganizationManagementOrganizationUniquenessGetRequest
      : Arbitrary[OrganizationManagementOrganizationUniquenessGetRequest] =
    Arbitrary(Gen.resultOf(OrganizationManagementOrganizationUniquenessGetRequest.apply))

  given arbOrganizationManagementPublicOrganizationUniquenessGetRequest
      : Arbitrary[OrganizationManagementPublicOrganizationUniquenessGetRequest] =
    Arbitrary(Gen.resultOf(OrganizationManagementPublicOrganizationUniquenessGetRequest.apply))
}
