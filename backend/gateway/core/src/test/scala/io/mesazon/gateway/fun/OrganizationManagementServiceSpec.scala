package io.mesazon.gateway.fun

import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.domain.to
import io.mesazon.gateway.clients.{EmailClient, S3ClientOrganizationMedia}
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.OrganizationManagementRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.{OrganizationManagementRepository, UserDetailsRepository}
import io.mesazon.gateway.service.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.state.AuthState
import io.mesazon.gateway.transform.given
import io.mesazon.gateway.utils.*
import io.mesazon.gateway.validation.domain.*
import io.mesazon.gateway.validation.service.*
import io.mesazon.testkit.base.ZWordSpecBase
import io.scalaland.chimney.dsl.*
import org.scalacheck.Gen
import zio.*

class OrganizationManagementServiceSpec
    extends ZWordSpecBase,
      OrganizationManagementSmithyArbitraries,
      RepositoryArbitraries {

  private def toOrganizationUser(
      organizationUserRow: OrganizationUserRow,
      userDetailsRow: UserDetailsRow,
  ): smithy.OrganizationUser =
    smithy.OrganizationUser(
      userID = organizationUserRow.userID.value,
      fullName = userDetailsRow.fullName.fold("")(_.value),
      email = userDetailsRow.email.value,
      userRole = organizationUserRow.userRole.transformInto[smithy.OrganizationUserRole],
    )

  private def toOrganizationManagementOrganizationGetResponse(
      organizationDetailsRow: OrganizationDetailsRow,
      organizationUsers: List[smithy.OrganizationUser],
      organizationLogoUrlOpt: Option[S3MediaUrl],
  ): smithy.OrganizationManagementOrganizationGetResponse =
    smithy.OrganizationManagementOrganizationGetResponse(
      organizationID = organizationDetailsRow.organizationID.value,
      name = organizationDetailsRow.name.value,
      slug = organizationDetailsRow.slug.value,
      tagline = organizationDetailsRow.tagline.map(_.value),
      emails = organizationDetailsRow.emails.map(organizationEmailEntry =>
        smithy.OrganizationEmailEntry(
          email = organizationEmailEntry.email.value,
          isDefault = organizationEmailEntry.isDefault,
        )
      ),
      phoneNumbers = organizationDetailsRow.phoneNumbers.map(organizationPhoneNumberEntry =>
        smithy.OrganizationPhoneNumberEntry(
          phoneNumber = smithy.PhoneNumberRequest(
            phoneNationalNumber = organizationPhoneNumberEntry.phoneNumber.value.phoneNationalNumber.value,
            phoneCountryCode = organizationPhoneNumberEntry.phoneNumber.value.phoneCountryCode.value,
          ),
          isDefault = organizationPhoneNumberEntry.isDefault,
        )
      ),
      addresses = organizationDetailsRow.addresses.map(organizationAddressEntry =>
        smithy.OrganizationAddressEntry(
          address = smithy.AddressRequest(
            addressLine1 = organizationAddressEntry.value.address.addressLine1.map(_.value),
            addressLine2 = organizationAddressEntry.value.address.addressLine2.map(_.value),
            city = organizationAddressEntry.value.address.city.map(_.value),
            postalCode = organizationAddressEntry.value.address.postalCode.map(_.value),
            country = organizationAddressEntry.value.address.country.map(_.value),
          ),
          addressType = organizationAddressEntry.value.addressType.transformInto[smithy.AddressType],
        )
      ),
      registrationNumber = organizationDetailsRow.registrationNumber.map(_.value),
      taxID = organizationDetailsRow.taxID.map(_.value),
      vatID = organizationDetailsRow.vatID.map(_.value),
      organizationStage = organizationDetailsRow.organizationStage.transformInto[smithy.OrganizationStage],
      logoUrl = organizationLogoUrlOpt.map(_.value),
      users = organizationUsers,
    )

  "OrganizationManagementService" when {
    "organizationManagementOrganizationPost" should {
      "successfully create organization for user in completed onboard stage" in withContext { context =>
        import context.*

        for {
          authedUser = arbitrarySample[AuthedUser]
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(userID = authedUser.userID, onboardStage = onboardStage)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationStage = OrganizationStage.DetailsProvided)

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.getUserDetails
              .expects(userDetailsRow.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            organizationManagementRepositoryMock.insertOrganization
              .expects(
                authedUser.userID,
                organizationDetailsRow.name,
                organizationDetailsRow.slug,
                organizationDetailsRow.tagline,
                organizationDetailsRow.emails,
                organizationDetailsRow.phoneNumbers,
                organizationDetailsRow.organizationStage,
                organizationDetailsRow.addresses,
                organizationDetailsRow.registrationNumber,
                organizationDetailsRow.taxID,
                organizationDetailsRow.vatID,
              )
              .returningZIO(organizationDetailsRow.organizationID)
              .once(),
            emailClientMock.sendOrganizationCreatedEmail
              .expects(userDetailsRow.email, organizationDetailsRow.name)
              .returningZIOUnit
              .once(),
          )

          organizationManagementOrganizationPostRequestSmithy =
            organizationDetailsRow.transformInto[smithy.OrganizationManagementOrganizationPostRequest]

          organizationManagementOrganizationPostResponse <-
            organizationManagementService
              .organizationManagementOrganizationPost(organizationManagementOrganizationPostRequestSmithy)

          _ = organizationManagementOrganizationPostResponse shouldBe smithy
            .OrganizationManagementOrganizationPostResponse(
              organizationDetailsRow.organizationID.value
            )
        } yield ()
      }

      "successfully create organization for user even if email client fails" in withContext { context =>
        import context.*

        for {
          authedUser = arbitrarySample[AuthedUser]
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(userID = authedUser.userID, onboardStage = onboardStage)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationStage = OrganizationStage.DetailsProvided)

          sendOrganizationCreatedEmailCounter <- counterRef

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(Some(userDetailsRow))
              .once(),
            organizationManagementRepositoryMock.insertOrganization
              .expects(
                authedUser.userID,
                organizationDetailsRow.name,
                organizationDetailsRow.slug,
                organizationDetailsRow.tagline,
                organizationDetailsRow.emails,
                organizationDetailsRow.phoneNumbers,
                organizationDetailsRow.organizationStage,
                organizationDetailsRow.addresses,
                organizationDetailsRow.registrationNumber,
                organizationDetailsRow.taxID,
                organizationDetailsRow.vatID,
              )
              .returningZIO(organizationDetailsRow.organizationID)
              .once(),
            emailClientMock.sendOrganizationCreatedEmail
              .expects(userDetailsRow.email, organizationDetailsRow.name)
              .returns(
                sendOrganizationCreatedEmailCounter.incrementAndGet *> ZIO.fail(
                  ServiceError.InternalServerError.UnexpectedError("Email service error")
                )
              )
              .once(),
          )

          organizationManagementOrganizationPostRequestSmithy =
            organizationDetailsRow.transformInto[smithy.OrganizationManagementOrganizationPostRequest]

          organizationManagementOrganizationPostResponse <-
            organizationManagementService
              .organizationManagementOrganizationPost(organizationManagementOrganizationPostRequestSmithy)

          _ = organizationManagementOrganizationPostResponse shouldBe smithy
            .OrganizationManagementOrganizationPostResponse(
              organizationDetailsRow.organizationID.value
            )

          sendOrganizationCreatedEmailCount <- sendOrganizationCreatedEmailCounter.get

          _ =
            sendOrganizationCreatedEmailCount shouldBe organizationManagementConfig.sendOrganizationCreatedEmailMaxRetries + 1
        } yield ()
      }

      "fail with UnexpectedError if user is not found" in withContext { context =>
        import context.*

        for {
          authedUser = arbitrarySample[AuthedUser]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.getUserDetails
              .expects(authedUser.userID)
              .returningZIO(None)
              .once(),
          )

          organizationManagementOrganizationPostRequestSmithy =
            arbitrarySample[smithy.OrganizationManagementOrganizationPostRequest]

          organizationManagementOrganizationPostResult <-
            organizationManagementService
              .organizationManagementOrganizationPost(organizationManagementOrganizationPostRequestSmithy)
              .either
          serviceError = organizationManagementOrganizationPostResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"User details not found for userID: [${authedUser.userID}]"
          )
        } yield ()
      }
    }

    "organizationManagementOrganizationGet" should {
      "successfully return the organization and a logo link, listing its users in the order the user details read returns them" in withContext {
        context =>
          import context.*

          for {
            organizationLogoImageAsset = arbitrarySample[OrganizationLogoImageAsset]
            organizationDetailsRow     = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = Some(organizationLogoImageAsset), isArchived = false)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowAdmin = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Admin,
            )
            organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.User,
            )
            userDetailsRowOwner = arbitrarySample[UserDetailsRow]
              .copy(userID = organizationUserRowOwner.userID, fullName = Some(arbitrarySample[FullName]))
            userDetailsRowAdmin = arbitrarySample[UserDetailsRow]
              .copy(userID = organizationUserRowAdmin.userID, fullName = Some(arbitrarySample[FullName]))
            userDetailsRowUser = arbitrarySample[UserDetailsRow]
              .copy(userID = organizationUserRowUser.userID, fullName = Some(arbitrarySample[FullName]))
            organizationLogoUrl = arbitrarySample[S3MediaUrl]

            _ = inSequence(
              organizationManagementRepositoryMock.getOrganization
                .expects(organizationDetailsRow.organizationID)
                .returningZIO(
                  Some(
                    OrganizationWithUsersRow(
                      organizationDetailsRow,
                      List(organizationUserRowOwner, organizationUserRowAdmin, organizationUserRowUser),
                    )
                  )
                )
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(
                  NonEmptyChunk(
                    organizationUserRowOwner.userID,
                    organizationUserRowAdmin.userID,
                    organizationUserRowUser.userID,
                  )
                )
                .returningZIO(List(userDetailsRowUser, userDetailsRowOwner, userDetailsRowAdmin))
                .once(),
              s3ClientOrganizationMediaMock.genMediaUrl
                .expects(organizationLogoImageAsset.value.imageNormalizedS3BucketKey.to[S3BucketKey])
                .returningZIO(organizationLogoUrl)
                .once(),
            )

            response <- organizationManagementService
              .organizationManagementOrganizationGet(organizationDetailsRow.organizationID.value)
              .either

            _ = response shouldBe Right(
              toOrganizationManagementOrganizationGetResponse(
                organizationDetailsRow,
                List(
                  toOrganizationUser(organizationUserRowUser, userDetailsRowUser),
                  toOrganizationUser(organizationUserRowOwner, userDetailsRowOwner),
                  toOrganizationUser(organizationUserRowAdmin, userDetailsRowAdmin),
                ),
                Some(organizationLogoUrl),
              )
            )
          } yield ()
      }

      "successfully return the organization without a logo link when it has no logo" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(logoImageAsset = None, isArchived = false)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          userDetailsRowOwner = arbitrarySample[UserDetailsRow]
            .copy(userID = organizationUserRowOwner.userID, fullName = Some(arbitrarySample[FullName]))

          _ = inSequence(
            organizationManagementRepositoryMock.getOrganization
              .expects(organizationDetailsRow.organizationID)
              .returningZIO(Some(OrganizationWithUsersRow(organizationDetailsRow, List(organizationUserRowOwner))))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(organizationUserRowOwner.userID))
              .returningZIO(List(userDetailsRowOwner))
              .once(),
          )

          response <- organizationManagementService
            .organizationManagementOrganizationGet(organizationDetailsRow.organizationID.value)
            .either

          _ = response shouldBe Right(
            toOrganizationManagementOrganizationGetResponse(
              organizationDetailsRow,
              List(toOrganizationUser(organizationUserRowOwner, userDetailsRowOwner)),
              None,
            )
          )
        } yield ()
      }

      "fail with an UnexpectedError when the organization does not exist" in withContext { context =>
        import context.*

        for {
          organizationID = arbitrarySample[OrganizationID]

          _ = inSequence(
            organizationManagementRepositoryMock.getOrganization
              .expects(organizationID)
              .returningZIO(None)
              .once()
          )

          organizationManagementOrganizationGetResult <- organizationManagementService
            .organizationManagementOrganizationGet(organizationID.value)
            .either
          serviceError = organizationManagementOrganizationGetResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"Organization not found for organizationID: [$organizationID]"
          )
        } yield ()
      }

      "fail with an UnexpectedError when the organization has no current users" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(logoImageAsset = None, isArchived = false)

          _ = inSequence(
            organizationManagementRepositoryMock.getOrganization
              .expects(organizationDetailsRow.organizationID)
              .returningZIO(Some(OrganizationWithUsersRow(organizationDetailsRow, Nil)))
              .once()
          )

          organizationManagementOrganizationGetResult <- organizationManagementService
            .organizationManagementOrganizationGet(organizationDetailsRow.organizationID.value)
            .either
          serviceError = organizationManagementOrganizationGetResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"Organization users not found for organizationID: [${organizationDetailsRow.organizationID}]"
          )
        } yield ()
      }

      "successfully leave out a user whose details do not come back, such as an archived account" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(logoImageAsset = None, isArchived = false)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.User,
            )
            userDetailsRowOwner = arbitrarySample[UserDetailsRow]
              .copy(userID = organizationUserRowOwner.userID, fullName = Some(arbitrarySample[FullName]))

            _ = inSequence(
              organizationManagementRepositoryMock.getOrganization
                .expects(organizationDetailsRow.organizationID)
                .returningZIO(
                  Some(
                    OrganizationWithUsersRow(
                      organizationDetailsRow,
                      List(organizationUserRowOwner, organizationUserRowArchived),
                    )
                  )
                )
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(NonEmptyChunk(organizationUserRowOwner.userID, organizationUserRowArchived.userID))
                .returningZIO(List(userDetailsRowOwner))
                .once(),
            )

            response <- organizationManagementService
              .organizationManagementOrganizationGet(organizationDetailsRow.organizationID.value)
              .either

            _ = response shouldBe Right(
              toOrganizationManagementOrganizationGetResponse(
                organizationDetailsRow,
                List(toOrganizationUser(organizationUserRowOwner, userDetailsRowOwner)),
                None,
              )
            )
          } yield ()
      }

      "fail with an UnexpectedError when a user has no full name" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(logoImageAsset = None, isArchived = false)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          userDetailsRowOwner =
            arbitrarySample[UserDetailsRow].copy(userID = organizationUserRowOwner.userID, fullName = None)

          _ = inSequence(
            organizationManagementRepositoryMock.getOrganization
              .expects(organizationDetailsRow.organizationID)
              .returningZIO(Some(OrganizationWithUsersRow(organizationDetailsRow, List(organizationUserRowOwner))))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(organizationUserRowOwner.userID))
              .returningZIO(List(userDetailsRowOwner))
              .once(),
          )

          organizationManagementOrganizationGetResult <- organizationManagementService
            .organizationManagementOrganizationGet(organizationDetailsRow.organizationID.value)
            .either
          serviceError = organizationManagementOrganizationGetResult.left.value

          _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
            s"Full name not found for userID: [${organizationUserRowOwner.userID}]"
          )
        } yield ()
      }

      "fail with the S3 error when the logo link cannot be signed" in withContext { context =>
        import context.*

        for {
          organizationLogoImageAsset = arbitrarySample[OrganizationLogoImageAsset]
          organizationDetailsRow     = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = Some(organizationLogoImageAsset), isArchived = false)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          userDetailsRowOwner = arbitrarySample[UserDetailsRow]
            .copy(userID = organizationUserRowOwner.userID, fullName = Some(arbitrarySample[FullName]))
          serviceErrorExpected = ServiceError.InternalServerError.UnexpectedError("S3 signing failed")

          _ = inSequence(
            organizationManagementRepositoryMock.getOrganization
              .expects(organizationDetailsRow.organizationID)
              .returningZIO(Some(OrganizationWithUsersRow(organizationDetailsRow, List(organizationUserRowOwner))))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(organizationUserRowOwner.userID))
              .returningZIO(List(userDetailsRowOwner))
              .once(),
            s3ClientOrganizationMediaMock.genMediaUrl
              .expects(organizationLogoImageAsset.value.imageNormalizedS3BucketKey.to[S3BucketKey])
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          organizationManagementOrganizationGetResult <- organizationManagementService
            .organizationManagementOrganizationGet(organizationDetailsRow.organizationID.value)
            .either
          serviceError = organizationManagementOrganizationGetResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }

      "fail with the repository error when the organization read fails" in withContext { context =>
        import context.*

        for {
          organizationID       = arbitrarySample[OrganizationID]
          serviceErrorExpected = ServiceError.InternalServerError.UnexpectedError("Database connection error")

          _ = inSequence(
            organizationManagementRepositoryMock.getOrganization
              .expects(organizationID)
              .failingZIO(serviceErrorExpected)
              .once()
          )

          organizationManagementOrganizationGetResult <- organizationManagementService
            .organizationManagementOrganizationGet(organizationID.value)
            .either
          serviceError = organizationManagementOrganizationGetResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }

    "organizationManagementOrganizationPut" should {
      "successfully update the details, role changes and removals the owner is allowed to make" in withContext {
        context =>
          import context.*

          for {
            authedUser               = arbitrarySample[AuthedUser]
            organizationID           = arbitrarySample[OrganizationID]
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowOwner.userID,
                userRole = OrganizationUserRole.Owner,
              )
            userDetailsRowUserPromoted      = arbitrarySample[UserDetailsRow]
            organizationUserRowUserPromoted = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowUserPromoted.userID,
                userRole = OrganizationUserRole.User,
              )
            userDetailsRowAdminDemoted      = arbitrarySample[UserDetailsRow]
            organizationUserRowAdminDemoted = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowAdminDemoted.userID,
                userRole = OrganizationUserRole.Admin,
              )
            userDetailsRowAdminRemoved      = arbitrarySample[UserDetailsRow]
            organizationUserRowAdminRemoved = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowAdminRemoved.userID,
                userRole = OrganizationUserRole.Admin,
              )
            userDetailsRowUserRemoved      = arbitrarySample[UserDetailsRow]
            organizationUserRowUserRemoved = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowUserRemoved.userID,
                userRole = OrganizationUserRole.User,
              )
            organizationManagementOrganizationPutRequest = arbitrarySample[OrganizationManagementOrganizationPutRequest]
              .copy(
                usersUpdate = List(
                  OrganizationUserUpdate(organizationUserRowUserPromoted.userID, OrganizationUserRole.Admin),
                  OrganizationUserUpdate(organizationUserRowAdminDemoted.userID, OrganizationUserRole.User),
                ),
                usersArchive = List(organizationUserRowAdminRemoved.userID, organizationUserRowUserRemoved.userID),
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getOrganizationUsers
                .expects(
                  organizationID,
                  NonEmptyChunk(
                    authedUser.userID,
                    organizationUserRowUserPromoted.userID,
                    organizationUserRowAdminDemoted.userID,
                    organizationUserRowAdminRemoved.userID,
                    organizationUserRowUserRemoved.userID,
                  ),
                )
                .returningZIO(
                  List(
                    organizationUserRowOwner,
                    organizationUserRowUserPromoted,
                    organizationUserRowAdminDemoted,
                    organizationUserRowAdminRemoved,
                    organizationUserRowUserRemoved,
                  )
                )
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(
                  NonEmptyChunk(
                    authedUser.userID,
                    organizationUserRowUserPromoted.userID,
                    organizationUserRowAdminDemoted.userID,
                    organizationUserRowAdminRemoved.userID,
                    organizationUserRowUserRemoved.userID,
                  )
                )
                .returningZIO(
                  List(
                    userDetailsRowOwner,
                    userDetailsRowUserPromoted,
                    userDetailsRowAdminDemoted,
                    userDetailsRowAdminRemoved,
                    userDetailsRowUserRemoved,
                  )
                )
                .once(),
              organizationManagementRepositoryMock.updateOrganization
                .expects(
                  organizationID,
                  None,
                  organizationManagementOrganizationPutRequest.name,
                  organizationManagementOrganizationPutRequest.slug,
                  organizationManagementOrganizationPutRequest.tagline,
                  organizationManagementOrganizationPutRequest.emails,
                  organizationManagementOrganizationPutRequest.phoneNumbers,
                  organizationManagementOrganizationPutRequest.addresses,
                  organizationManagementOrganizationPutRequest.registrationNumber,
                  organizationManagementOrganizationPutRequest.taxID,
                  organizationManagementOrganizationPutRequest.vatID,
                  None,
                  List(
                    OrganizationUserUpdateInput(organizationUserRowUserPromoted.userID, OrganizationUserRole.Admin),
                    OrganizationUserUpdateInput(organizationUserRowAdminDemoted.userID, OrganizationUserRole.User),
                  ),
                  List(
                    OrganizationUserArchiveInput(organizationUserRowAdminRemoved.userID),
                    OrganizationUserArchiveInput(organizationUserRowUserRemoved.userID),
                  ),
                )
                .returningZIOUnit
                .once(),
            )

            response <- organizationManagementService
              .organizationManagementOrganizationPut(
                organizationID.value,
                organizationManagementOrganizationPutRequest
                  .transformInto[smithy.OrganizationManagementOrganizationPutRequest],
              )
              .either

            _ = response shouldBe Right(())
          } yield ()
      }

      "successfully let an admin promote a user and remove a user" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdmin.userID,
              userRole = OrganizationUserRole.Admin,
            )
          userDetailsRowUserPromoted      = arbitrarySample[UserDetailsRow]
          organizationUserRowUserPromoted = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowUserPromoted.userID,
              userRole = OrganizationUserRole.User,
            )
          userDetailsRowUserRemoved      = arbitrarySample[UserDetailsRow]
          organizationUserRowUserRemoved = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowUserRemoved.userID,
              userRole = OrganizationUserRole.User,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(
                organizationID,
                NonEmptyChunk(
                  authedUser.userID,
                  organizationUserRowUserPromoted.userID,
                  organizationUserRowUserRemoved.userID,
                ),
              )
              .returningZIO(
                List(organizationUserRowAdmin, organizationUserRowUserPromoted, organizationUserRowUserRemoved)
              )
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(
                NonEmptyChunk(
                  authedUser.userID,
                  organizationUserRowUserPromoted.userID,
                  organizationUserRowUserRemoved.userID,
                )
              )
              .returningZIO(
                List(userDetailsRowAdmin, userDetailsRowUserPromoted, userDetailsRowUserRemoved)
              )
              .once(),
            organizationManagementRepositoryMock.updateOrganization
              .expects(
                organizationID,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                List(OrganizationUserUpdateInput(organizationUserRowUserPromoted.userID, OrganizationUserRole.Admin)),
                List(OrganizationUserArchiveInput(organizationUserRowUserRemoved.userID)),
              )
              .returningZIOUnit
              .once(),
          )

          response <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(
                usersUpdate = List(
                  smithy.OrganizationUserUpdate(
                    organizationUserRowUserPromoted.userID.value,
                    smithy.OrganizationUserRole.Admin,
                  )
                ),
                usersArchive = List(organizationUserRowUserRemoved.userID.value),
              ),
            )
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "successfully drop the role change of a user who is also being removed" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
          userDetailsRowUserRemoved      = arbitrarySample[UserDetailsRow]
          organizationUserRowUserRemoved = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowUserRemoved.userID,
              userRole = OrganizationUserRole.User,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowUserRemoved.userID))
              .returningZIO(List(organizationUserRowOwner, organizationUserRowUserRemoved))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID, organizationUserRowUserRemoved.userID))
              .returningZIO(
                List(userDetailsRowOwner, userDetailsRowUserRemoved)
              )
              .once(),
            organizationManagementRepositoryMock.updateOrganization
              .expects(
                organizationID,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                Nil,
                List(OrganizationUserArchiveInput(organizationUserRowUserRemoved.userID)),
              )
              .returningZIOUnit
              .once(),
          )

          response <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(
                usersUpdate = List(
                  smithy.OrganizationUserUpdate(
                    organizationUserRowUserRemoved.userID.value,
                    smithy.OrganizationUserRole.Admin,
                  )
                ),
                usersArchive = List(organizationUserRowUserRemoved.userID.value),
              ),
            )
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "successfully skip the removal of a user outside the organization, passing nothing to archive" in withContext {
        context =>
          import context.*

          for {
            authedUser               = arbitrarySample[AuthedUser]
            organizationID           = arbitrarySample[OrganizationID]
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowOwner.userID,
                userRole = OrganizationUserRole.Owner,
              )
            userIDOutsideOrganization = arbitrarySample[UserID]

            _ = userIDOutsideOrganization shouldNot equal(authedUser.userID)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getOrganizationUsers
                .expects(organizationID, NonEmptyChunk(authedUser.userID, userIDOutsideOrganization))
                .returningZIO(List(organizationUserRowOwner))
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(NonEmptyChunk(authedUser.userID, userIDOutsideOrganization))
                .returningZIO(
                  List(userDetailsRowOwner)
                )
                .once(),
              organizationManagementRepositoryMock.updateOrganization
                .expects(
                  organizationID,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  Nil,
                  Nil,
                )
                .returningZIOUnit
                .once(),
            )

            response <- organizationManagementService
              .organizationManagementOrganizationPut(
                organizationID.value,
                smithy
                  .OrganizationManagementOrganizationPutRequest(usersArchive = List(userIDOutsideOrganization.value)),
              )
              .either

            _ = response shouldBe Right(())
          } yield ()
      }

      "successfully skip the removal of a member whose account is archived, passing nothing to archive" in withContext {
        context =>
          import context.*

          for {
            authedUser               = arbitrarySample[AuthedUser]
            organizationID           = arbitrarySample[OrganizationID]
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowOwner.userID,
                userRole = OrganizationUserRole.Owner,
              )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow]
              .copy(organizationID = organizationID, userRole = OrganizationUserRole.User)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getOrganizationUsers
                .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowArchived.userID))
                .returningZIO(List(organizationUserRowOwner, organizationUserRowArchived))
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(NonEmptyChunk(authedUser.userID, organizationUserRowArchived.userID))
                .returningZIO(List(userDetailsRowOwner))
                .once(),
              organizationManagementRepositoryMock.updateOrganization
                .expects(
                  organizationID,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  None,
                  Nil,
                  Nil,
                )
                .returningZIOUnit
                .once(),
            )

            response <- organizationManagementService
              .organizationManagementOrganizationPut(
                organizationID.value,
                smithy.OrganizationManagementOrganizationPutRequest(
                  usersArchive = List(organizationUserRowArchived.userID.value)
                ),
              )
              .either

            _ = response shouldBe Right(())
          } yield ()
      }

      "fail with a ValidationError and call no repository when a field is invalid" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          organizationID = arbitrarySample[OrganizationID]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once()
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(name = Some("")),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        } yield ()
      }

      "fail with a ForbiddenError when the role list names the requesting user" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdmin.userID,
              userRole = OrganizationUserRole.Admin,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID))
              .returningZIO(List(organizationUserRowAdmin))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID))
              .returningZIO(
                List(userDetailsRowAdmin)
              )
              .once(),
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(
                usersUpdate =
                  List(smithy.OrganizationUserUpdate(authedUser.userID.value, smithy.OrganizationUserRole.User))
              ),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganization",
            s"User [${authedUser.userID}] cannot change their own role",
          )
        } yield ()
      }

      "fail with a ForbiddenError when the role list names a user outside the organization" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
          userIDOutsideOrganization = arbitrarySample[UserID]

          _ = userIDOutsideOrganization shouldNot equal(authedUser.userID)

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID, userIDOutsideOrganization))
              .returningZIO(List(organizationUserRowOwner))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID, userIDOutsideOrganization))
              .returningZIO(
                List(userDetailsRowOwner)
              )
              .once(),
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(
                usersUpdate = List(
                  smithy.OrganizationUserUpdate(userIDOutsideOrganization.value, smithy.OrganizationUserRole.Admin)
                )
              ),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganization",
            s"User [$userIDOutsideOrganization] is not a current user of organization [$organizationID]",
          )
        } yield ()
      }

      "fail with a ForbiddenError when the role list names a member whose account is archived" in withContext {
        context =>
          import context.*

          for {
            authedUser               = arbitrarySample[AuthedUser]
            organizationID           = arbitrarySample[OrganizationID]
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowOwner.userID,
                userRole = OrganizationUserRole.Owner,
              )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow]
              .copy(organizationID = organizationID, userRole = OrganizationUserRole.User)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getOrganizationUsers
                .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowArchived.userID))
                .returningZIO(List(organizationUserRowOwner, organizationUserRowArchived))
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(NonEmptyChunk(authedUser.userID, organizationUserRowArchived.userID))
                .returningZIO(List(userDetailsRowOwner))
                .once(),
            )

            organizationManagementOrganizationPutResult <- organizationManagementService
              .organizationManagementOrganizationPut(
                organizationID.value,
                smithy.OrganizationManagementOrganizationPutRequest(
                  usersUpdate = List(
                    smithy.OrganizationUserUpdate(
                      organizationUserRowArchived.userID.value,
                      smithy.OrganizationUserRole.Admin,
                    )
                  )
                ),
              )
              .either
            serviceError = organizationManagementOrganizationPutResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "updateOrganization",
              s"User [${organizationUserRowArchived.userID}] is not a current user of organization [$organizationID]",
            )
          } yield ()
      }

      "fail with a ForbiddenError when the role list names the owner" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdmin.userID,
              userRole = OrganizationUserRole.Admin,
            )
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowOwner.userID))
              .returningZIO(List(organizationUserRowAdmin, organizationUserRowOwner))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID, organizationUserRowOwner.userID))
              .returningZIO(
                List(userDetailsRowAdmin, userDetailsRowOwner)
              )
              .once(),
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(
                usersUpdate = List(
                  smithy.OrganizationUserUpdate(organizationUserRowOwner.userID.value, smithy.OrganizationUserRole.User)
                )
              ),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganization",
            s"User [${organizationUserRowOwner.userID}] is the owner of organization [$organizationID]; ownership moves only by handover",
          )
        } yield ()
      }

      "fail with a ForbiddenError when an admin names another admin in the role list" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdmin.userID,
              userRole = OrganizationUserRole.Admin,
            )
          userDetailsRowAdminOther      = arbitrarySample[UserDetailsRow]
          organizationUserRowAdminOther = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdminOther.userID,
              userRole = OrganizationUserRole.Admin,
            )
          organizationUserRoleNew =
            arbitrarySample(
              Gen.oneOf(OrganizationUserRole.values.filterNot(_ == OrganizationUserRole.Owner).toIndexedSeq)
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowAdminOther.userID))
              .returningZIO(List(organizationUserRowAdmin, organizationUserRowAdminOther))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID, organizationUserRowAdminOther.userID))
              .returningZIO(
                List(userDetailsRowAdmin, userDetailsRowAdminOther)
              )
              .once(),
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(
                usersUpdate = List(
                  smithy.OrganizationUserUpdate(
                    organizationUserRowAdminOther.userID.value,
                    organizationUserRoleNew.transformInto[smithy.OrganizationUserRole],
                  )
                )
              ),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganization",
            s"An admin cannot change the role of another admin [${organizationUserRowAdminOther.userID}]",
          )
        } yield ()
      }

      "fail with a ForbiddenError when an admin names another admin with the role that admin already has" in withContext {
        context =>
          import context.*

          for {
            authedUser               = arbitrarySample[AuthedUser]
            organizationID           = arbitrarySample[OrganizationID]
            userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowAdmin.userID,
                userRole = OrganizationUserRole.Admin,
              )
            userDetailsRowAdminOther      = arbitrarySample[UserDetailsRow]
            organizationUserRowAdminOther = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowAdminOther.userID,
                userRole = OrganizationUserRole.Admin,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getOrganizationUsers
                .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowAdminOther.userID))
                .returningZIO(List(organizationUserRowAdmin, organizationUserRowAdminOther))
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(NonEmptyChunk(authedUser.userID, organizationUserRowAdminOther.userID))
                .returningZIO(
                  List(userDetailsRowAdmin, userDetailsRowAdminOther)
                )
                .once(),
            )

            organizationManagementOrganizationPutResult <- organizationManagementService
              .organizationManagementOrganizationPut(
                organizationID.value,
                smithy.OrganizationManagementOrganizationPutRequest(
                  usersUpdate = List(
                    smithy.OrganizationUserUpdate(
                      organizationUserRowAdminOther.userID.value,
                      smithy.OrganizationUserRole.Admin,
                    )
                  )
                ),
              )
              .either
            serviceError = organizationManagementOrganizationPutResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "updateOrganization",
              s"An admin cannot change the role of another admin [${organizationUserRowAdminOther.userID}]",
            )
          } yield ()
      }

      "fail with a ForbiddenError when the removal list names the owner" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdmin.userID,
              userRole = OrganizationUserRole.Admin,
            )
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowOwner.userID))
              .returningZIO(List(organizationUserRowAdmin, organizationUserRowOwner))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID, organizationUserRowOwner.userID))
              .returningZIO(
                List(userDetailsRowAdmin, userDetailsRowOwner)
              )
              .once(),
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy
                .OrganizationManagementOrganizationPutRequest(usersArchive =
                  List(organizationUserRowOwner.userID.value)
                ),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganization",
            s"User [${organizationUserRowOwner.userID}] is the owner of organization [$organizationID] and cannot be removed",
          )
        } yield ()
      }

      "fail with a ForbiddenError when an admin names another admin in the removal list" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdmin.userID,
              userRole = OrganizationUserRole.Admin,
            )
          userDetailsRowAdminOther      = arbitrarySample[UserDetailsRow]
          organizationUserRowAdminOther = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowAdminOther.userID,
              userRole = OrganizationUserRole.Admin,
            )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID, organizationUserRowAdminOther.userID))
              .returningZIO(List(organizationUserRowAdmin, organizationUserRowAdminOther))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID, organizationUserRowAdminOther.userID))
              .returningZIO(
                List(userDetailsRowAdmin, userDetailsRowAdminOther)
              )
              .once(),
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(
                usersArchive = List(organizationUserRowAdminOther.userID.value)
              ),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganization",
            s"An admin cannot remove another admin [${organizationUserRowAdminOther.userID}]",
          )
        } yield ()
      }

      "fail with a ForbiddenError for the first refused role change before any refused removal" in withContext {
        context =>
          import context.*

          for {
            authedUser               = arbitrarySample[AuthedUser]
            organizationID           = arbitrarySample[OrganizationID]
            userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
            organizationUserRowAdmin = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowAdmin.userID,
                userRole = OrganizationUserRole.Admin,
              )
            userDetailsRowUser      = arbitrarySample[UserDetailsRow]
            organizationUserRowUser = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowUser.userID,
                userRole = OrganizationUserRole.User,
              )
            userDetailsRowAdminOther      = arbitrarySample[UserDetailsRow]
            organizationUserRowAdminOther = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowAdminOther.userID,
                userRole = OrganizationUserRole.Admin,
              )
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow]
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationID,
                userID = userDetailsRowOwner.userID,
                userRole = OrganizationUserRole.Owner,
              )

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getOrganizationUsers
                .expects(
                  organizationID,
                  NonEmptyChunk(
                    authedUser.userID,
                    organizationUserRowUser.userID,
                    organizationUserRowAdminOther.userID,
                    organizationUserRowOwner.userID,
                  ),
                )
                .returningZIO(
                  List(
                    organizationUserRowAdmin,
                    organizationUserRowUser,
                    organizationUserRowAdminOther,
                    organizationUserRowOwner,
                  )
                )
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(
                  NonEmptyChunk(
                    authedUser.userID,
                    organizationUserRowUser.userID,
                    organizationUserRowAdminOther.userID,
                    organizationUserRowOwner.userID,
                  )
                )
                .returningZIO(
                  List(userDetailsRowAdmin, userDetailsRowUser, userDetailsRowAdminOther, userDetailsRowOwner)
                )
                .once(),
            )

            organizationManagementOrganizationPutResult <- organizationManagementService
              .organizationManagementOrganizationPut(
                organizationID.value,
                smithy.OrganizationManagementOrganizationPutRequest(
                  usersUpdate = List(
                    smithy
                      .OrganizationUserUpdate(organizationUserRowUser.userID.value, smithy.OrganizationUserRole.Admin),
                    smithy.OrganizationUserUpdate(
                      organizationUserRowAdminOther.userID.value,
                      smithy.OrganizationUserRole.User,
                    ),
                  ),
                  usersArchive = List(organizationUserRowOwner.userID.value),
                ),
              )
              .either
            serviceError = organizationManagementOrganizationPutResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "updateOrganization",
              s"An admin cannot change the role of another admin [${organizationUserRowAdminOther.userID}]",
            )
          } yield ()
      }

      "fail with an UnexpectedError when the requesting user is no longer a current user of the organization" in withContext {
        context =>
          import context.*

          for {
            authedUser               = arbitrarySample[AuthedUser]
            organizationID           = arbitrarySample[OrganizationID]
            userDetailsRowRequesting = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              organizationManagementRepositoryMock.getOrganizationUsers
                .expects(organizationID, NonEmptyChunk(authedUser.userID))
                .returningZIO(Nil)
                .once(),
              userDetailsRepositoryMock.getUserDetailsByUserIDs
                .expects(NonEmptyChunk(authedUser.userID))
                .returningZIO(List(userDetailsRowRequesting))
                .once(),
            )

            organizationManagementOrganizationPutResult <- organizationManagementService
              .organizationManagementOrganizationPut(
                organizationID.value,
                smithy
                  .OrganizationManagementOrganizationPutRequest(name = Some(arbitrarySample[OrganizationName].value)),
              )
              .either
            serviceError = organizationManagementOrganizationPutResult.left.value

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"Organization user not found for organization ID: [$organizationID] and user ID: [${authedUser.userID}]"
            )
          } yield ()
      }

      "fail with the repository error when the update fails" in withContext { context =>
        import context.*

        for {
          authedUser               = arbitrarySample[AuthedUser]
          organizationID           = arbitrarySample[OrganizationID]
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(userID = authedUser.userID)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
          organizationName     = arbitrarySample[OrganizationName]
          serviceErrorExpected = ServiceError.ConflictError.UniqueConstraintViolation(
            "An organization with the given slug already exists",
            new RuntimeException("duplicate key"),
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.getOrganizationUsers
              .expects(organizationID, NonEmptyChunk(authedUser.userID))
              .returningZIO(List(organizationUserRowOwner))
              .once(),
            userDetailsRepositoryMock.getUserDetailsByUserIDs
              .expects(NonEmptyChunk(authedUser.userID))
              .returningZIO(
                List(userDetailsRowOwner)
              )
              .once(),
            organizationManagementRepositoryMock.updateOrganization
              .expects(
                organizationID,
                None,
                Some(organizationName),
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                Nil,
                Nil,
              )
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          organizationManagementOrganizationPutResult <- organizationManagementService
            .organizationManagementOrganizationPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationPutRequest(name = Some(organizationName.value)),
            )
            .either
          serviceError = organizationManagementOrganizationPutResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }

    "organizationManagementOrganizationUniquenessGet" should {
      "successfully report whether the slug is free, ignoring the organization's own slug" in withContext { context =>
        import context.*

        for {
          organizationID   = arbitrarySample[OrganizationID]
          organizationSlug = arbitrarySample[OrganizationSlug]
          isSlugUnique     = arbitrarySample[Boolean]

          _ = inSequence(
            organizationManagementRepositoryMock.isUniqueOrganizationSlug
              .expects(organizationSlug, Some(organizationID))
              .returningZIO(isSlugUnique)
              .once()
          )

          response <- organizationManagementService
            .organizationManagementOrganizationUniquenessGet(organizationID.value, Some(organizationSlug.value))
            .either

          _ = response shouldBe Right(smithy.OrganizationManagementOrganizationUniquenessGetResponse(isSlugUnique))
        } yield ()
      }

      "fail with a ValidationError and call no repository when the slug is missing" in withContext { context =>
        import context.*

        for {
          organizationID = arbitrarySample[OrganizationID]

          organizationManagementOrganizationUniquenessGetResult <- organizationManagementService
            .organizationManagementOrganizationUniquenessGet(organizationID.value, None)
            .either
          serviceError = organizationManagementOrganizationUniquenessGetResult.left.value

          _ = serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        } yield ()
      }
    }

    "organizationManagementPublicOrganizationUniquenessGet" should {
      "successfully report whether the slug is free across every organization" in withContext { context =>
        import context.*

        for {
          organizationSlug = arbitrarySample[OrganizationSlug]
          isSlugUnique     = arbitrarySample[Boolean]

          _ = inSequence(
            organizationManagementRepositoryMock.isUniqueOrganizationSlug
              .expects(organizationSlug, None)
              .returningZIO(isSlugUnique)
              .once()
          )

          response <- organizationManagementService
            .organizationManagementPublicOrganizationUniquenessGet(Some(organizationSlug.value))
            .either

          _ = response shouldBe Right(
            smithy.OrganizationManagementPublicOrganizationUniquenessGetResponse(isSlugUnique)
          )
        } yield ()
      }

      "fail with a ValidationError and call no repository when the slug is missing" in withContext { context =>
        import context.*

        for {

          organizationManagementPublicOrganizationUniquenessGetResult <- organizationManagementService
            .organizationManagementPublicOrganizationUniquenessGet(None)
            .either
          serviceError = organizationManagementPublicOrganizationUniquenessGetResult.left.value

          _ = serviceError shouldBe a[ServiceError.BadRequestError.ValidationError]
        } yield ()
      }
    }

    "organizationManagementOrganizationOwnerPut" should {
      "successfully hand ownership over from the requesting user to the named user" in withContext { context =>
        import context.*

        for {
          authedUser             = arbitrarySample[AuthedUser]
          organizationID         = arbitrarySample[OrganizationID]
          userIDOwnerNew         = arbitrarySample[UserID]
          userDetailsRowOwnerNew = arbitrarySample[UserDetailsRow].copy(userID = userIDOwnerNew)

          _ = userIDOwnerNew shouldNot equal(authedUser.userID)

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.getUserDetails
              .expects(userIDOwnerNew)
              .returningZIO(Some(userDetailsRowOwnerNew))
              .once(),
            organizationManagementRepositoryMock.updateOrganizationOwner
              .expects(organizationID, authedUser.userID, userIDOwnerNew)
              .returningZIOUnit
              .once(),
          )

          response <- organizationManagementService
            .organizationManagementOrganizationOwnerPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationOwnerPutRequest(userIDOwnerNew.value),
            )
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "fail with a ValidationError and call no repository when the owner names themselves" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          organizationID = arbitrarySample[OrganizationID]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once()
          )

          organizationManagementOrganizationOwnerPutResult <- organizationManagementService
            .organizationManagementOrganizationOwnerPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationOwnerPutRequest(authedUser.userID.value),
            )
            .either
          serviceError = organizationManagementOrganizationOwnerPutResult.left.value

          _ = serviceError shouldBe ServiceError.BadRequestError.ValidationError(
            invalidFields = List(
              ServiceError.BadRequestError.InvalidFieldError(
                "userID",
                "Cannot hand over ownership to yourself",
                List(authedUser.userID.value.toString),
              )
            )
          )
        } yield ()
      }

      "fail with a ForbiddenError and call no repository write when the named user's account is archived" in withContext {
        context =>
          import context.*

          for {
            authedUser     = arbitrarySample[AuthedUser]
            organizationID = arbitrarySample[OrganizationID]
            userIDOwnerNew = arbitrarySample[UserID]

            _ = inSequence(
              (() => authStateMock.get).expects().returningZIO(authedUser).once(),
              userDetailsRepositoryMock.getUserDetails
                .expects(userIDOwnerNew)
                .returningZIO(None)
                .once(),
            )

            organizationManagementOrganizationOwnerPutResult <- organizationManagementService
              .organizationManagementOrganizationOwnerPut(
                organizationID.value,
                smithy.OrganizationManagementOrganizationOwnerPutRequest(userIDOwnerNew.value),
              )
              .either
            serviceError = organizationManagementOrganizationOwnerPutResult.left.value

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "updateOrganizationOwner",
              s"User [$userIDOwnerNew] is not a current user of organization [$organizationID]",
            )
          } yield ()
      }

      "fail with the repository error when the handover is refused" in withContext { context =>
        import context.*

        for {
          authedUser             = arbitrarySample[AuthedUser]
          organizationID         = arbitrarySample[OrganizationID]
          userIDOwnerNew         = arbitrarySample[UserID]
          userDetailsRowOwnerNew = arbitrarySample[UserDetailsRow].copy(userID = userIDOwnerNew)
          serviceErrorExpected   = ServiceError.ForbiddenError.InvalidAction(
            "updateOrganizationOwner",
            s"User [$userIDOwnerNew] is not a current user of organization [$organizationID]",
          )

          _ = userIDOwnerNew shouldNot equal(authedUser.userID)

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            userDetailsRepositoryMock.getUserDetails
              .expects(userIDOwnerNew)
              .returningZIO(Some(userDetailsRowOwnerNew))
              .once(),
            organizationManagementRepositoryMock.updateOrganizationOwner
              .expects(organizationID, authedUser.userID, userIDOwnerNew)
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          organizationManagementOrganizationOwnerPutResult <- organizationManagementService
            .organizationManagementOrganizationOwnerPut(
              organizationID.value,
              smithy.OrganizationManagementOrganizationOwnerPutRequest(userIDOwnerNew.value),
            )
            .either
          serviceError = organizationManagementOrganizationOwnerPutResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }

    "organizationManagementOrganizationUserLeavePut" should {
      "successfully archive the requesting user's membership" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          organizationID = arbitrarySample[OrganizationID]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.archiveOrganizationUser
              .expects(organizationID, authedUser.userID)
              .returningZIOUnit
              .once(),
          )

          response <- organizationManagementService
            .organizationManagementOrganizationUserLeavePut(organizationID.value)
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "fail with the repository error when leaving is refused" in withContext { context =>
        import context.*

        for {
          authedUser           = arbitrarySample[AuthedUser]
          organizationID       = arbitrarySample[OrganizationID]
          serviceErrorExpected = ServiceError.ForbiddenError.InvalidAction(
            "archiveOrganizationUser",
            s"User [${authedUser.userID}] is the owner of organization [$organizationID] and cannot leave; hand over ownership first",
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.archiveOrganizationUser
              .expects(organizationID, authedUser.userID)
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          organizationManagementOrganizationUserLeavePutResult <- organizationManagementService
            .organizationManagementOrganizationUserLeavePut(organizationID.value)
            .either
          serviceError = organizationManagementOrganizationUserLeavePutResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }

    "organizationManagementOrganizationArchivePut" should {
      "successfully archive the organization as the requesting user" in withContext { context =>
        import context.*

        for {
          authedUser     = arbitrarySample[AuthedUser]
          organizationID = arbitrarySample[OrganizationID]

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.archiveOrganization
              .expects(organizationID, authedUser.userID)
              .returningZIOUnit
              .once(),
          )

          response <- organizationManagementService
            .organizationManagementOrganizationArchivePut(organizationID.value)
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "fail with the repository error when the archive is refused" in withContext { context =>
        import context.*

        for {
          authedUser           = arbitrarySample[AuthedUser]
          organizationID       = arbitrarySample[OrganizationID]
          serviceErrorExpected = ServiceError.ForbiddenError.InvalidAction(
            "archiveOrganization",
            s"User [${authedUser.userID}] is not the owner of organization [$organizationID]",
          )

          _ = inSequence(
            (() => authStateMock.get).expects().returningZIO(authedUser).once(),
            organizationManagementRepositoryMock.archiveOrganization
              .expects(organizationID, authedUser.userID)
              .failingZIO(serviceErrorExpected)
              .once(),
          )

          organizationManagementOrganizationArchivePutResult <- organizationManagementService
            .organizationManagementOrganizationArchivePut(organizationID.value)
            .either
          serviceError = organizationManagementOrganizationArchivePutResult.left.value

          _ = serviceError shouldBe serviceErrorExpected
        } yield ()
      }
    }
  }

  private final case class Context(
      organizationManagementConfig: OrganizationManagementConfig,
      authStateMock: AuthState,
      userDetailsRepositoryMock: UserDetailsRepository,
      organizationManagementRepositoryMock: OrganizationManagementRepository,
      emailClientMock: EmailClient,
      s3ClientOrganizationMediaMock: S3ClientOrganizationMedia,
      organizationManagementService: smithy.OrganizationManagementService[ServiceTask],
  )

  private def withContext[A](f: Context => Task[A]): A =
    ZIO
      .serviceWithZIO[Context](f)
      .provide(
        ZLayer.fromFunction(Context.apply),
        ZLayer.succeed(
          OrganizationManagementConfig(
            sendOrganizationCreatedEmailMaxRetries = 5,
            sendOrganizationCreatedEmailRetryDelay = 1.millis,
          )
        ),
        ZLayer.succeed(PhoneNumberValidatorConfig(supportedPhoneRegions = Set("GB", "CY"))),
        ZLayer.succeed(mock[AuthState]),
        ZLayer.succeed(mock[UserDetailsRepository]),
        ZLayer.succeed(mock[OrganizationManagementRepository]),
        ZLayer.succeed(mock[EmailClient]),
        ZLayer.succeed(mock[S3ClientOrganizationMedia]),
        OrganizationManagementService.local,
        PhoneNumberUtil.live,
        OrganizationManagementRequestValidator.live,
        EmailValidator.live,
        AddressValidator.live,
        PhoneNumberDomainValidator.live,
      )
      .zioValue
}
