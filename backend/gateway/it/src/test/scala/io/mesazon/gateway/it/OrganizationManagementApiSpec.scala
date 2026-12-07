package io.mesazon.gateway.it

import com.dimafeng.testcontainers.DockerComposeContainer
import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient
import io.mesazon.gateway.it.client.GatewayClient.given
import io.mesazon.gateway.it.harness.GatewayAcceptanceTest
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.*
import io.scalaland.chimney.dsl.*
import org.scalatest.DoNotDiscover
import smithy4s.Nullable
import sttp.model.*
import zio.*

@DoNotDiscover
class OrganizationManagementApiSpec(dockerComposeContainer: => DockerComposeContainer)
    extends GatewayAcceptanceTest(dockerComposeContainer),
      OrganizationManagementSmithyArbitraries,
      RepositoryArbitraries {

  override def beforeEach(): Unit = {
    super.beforeEach()

    withContext { context =>
      import context.*

      for {
        _ <- postgresClient.truncateTable(
          repositoryConfig.schema,
          repositoryConfig.userDetailsTable,
          repositoryConfig.organizationDetailsTable,
          repositoryConfig.organizationUserTable,
        )
        _ <- mailHogClient.clearInbox()
      } yield ()
    }
  }

  "Organization Management Service API" when {
    "POST /organization-management/organization" should {
      "successfully create organization" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          organizationManagementOrganizationPostRequest = arbitrarySample[OrganizationManagementOrganizationPostRequest]

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationManagementOrganizationPostResponse <- gatewayClient
            .organizationManagementOrganizationPost[smithy.InternalServerError](
              organizationManagementOrganizationPostRequest
                .transformInto[smithy.OrganizationManagementOrganizationPostRequest],
              Some(accessJwt.accessToken),
            )

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll should have size 1
          _ = organizationDetailsRowsAll.head shouldBe OrganizationDetailsRow(
            organizationID = organizationDetailsRowsAll.head.organizationID,
            name = organizationManagementOrganizationPostRequest.name,
            slug = organizationManagementOrganizationPostRequest.slug,
            tagline = organizationManagementOrganizationPostRequest.tagline,
            emails = organizationManagementOrganizationPostRequest.emails,
            phoneNumbers = organizationManagementOrganizationPostRequest.phoneNumbers,
            organizationStage = OrganizationStage.DetailsProvided,
            addresses = organizationManagementOrganizationPostRequest.addresses,
            registrationNumber = organizationManagementOrganizationPostRequest.registrationNumber,
            taxID = organizationManagementOrganizationPostRequest.taxID,
            vatID = organizationManagementOrganizationPostRequest.vatID,
            logoImageAsset = None,
            isArchived = false,
            createdAt = organizationDetailsRowsAll.head.createdAt,
            updatedAt = organizationDetailsRowsAll.head.updatedAt,
          )

          _ = organizationManagementOrganizationPostResponse.code shouldBe StatusCode.Ok
          _ = organizationManagementOrganizationPostResponse.body.value shouldBe smithy
            .OrganizationManagementOrganizationPostResponse(organizationID =
              organizationDetailsRowsAll.head.organizationID.value
            )

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 1

          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationUserRowsAll should have size 1
          _ = organizationUserRowsAll.head shouldBe OrganizationUserRow(
            organizationID = organizationDetailsRowsAll.head.organizationID,
            organizationUserID = organizationUserRowsAll.head.organizationUserID,
            userID = userDetailsRow.userID,
            userRole = OrganizationUserRole.Owner,
            isArchived = false,
            createdAt = organizationUserRowsAll.head.createdAt,
            updatedAt = organizationUserRowsAll.head.updatedAt,
          )
        } yield ()
      }

      "successfully create organization with only the required fields" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          organizationManagementOrganizationPostRequest = OrganizationManagementOrganizationPostRequest(
            name = arbitrarySample[OrganizationName],
            slug = arbitrarySample[OrganizationSlug],
            tagline = None,
            emails = List.empty,
            phoneNumbers = List.empty,
            addresses = List.empty,
            registrationNumber = None,
            taxID = None,
            vatID = None,
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationManagementOrganizationPostResponse <- gatewayClient
            .organizationManagementOrganizationPost[smithy.InternalServerError](
              organizationManagementOrganizationPostRequest
                .transformInto[smithy.OrganizationManagementOrganizationPostRequest],
              Some(accessJwt.accessToken),
            )

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll should have size 1
          _ = organizationDetailsRowsAll.head shouldBe OrganizationDetailsRow(
            organizationID = organizationDetailsRowsAll.head.organizationID,
            name = organizationManagementOrganizationPostRequest.name,
            slug = organizationManagementOrganizationPostRequest.slug,
            tagline = None,
            emails = List.empty,
            phoneNumbers = List.empty,
            organizationStage = OrganizationStage.DetailsProvided,
            addresses = List.empty,
            registrationNumber = None,
            taxID = None,
            vatID = None,
            logoImageAsset = None,
            isArchived = false,
            createdAt = organizationDetailsRowsAll.head.createdAt,
            updatedAt = organizationDetailsRowsAll.head.updatedAt,
          )

          _ = organizationManagementOrganizationPostResponse.code shouldBe StatusCode.Ok
          _ = organizationManagementOrganizationPostResponse.body.value shouldBe smithy
            .OrganizationManagementOrganizationPostResponse(organizationID =
              organizationDetailsRowsAll.head.organizationID.value
            )

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 1

          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationUserRowsAll should have size 1
          _ = organizationUserRowsAll.head shouldBe OrganizationUserRow(
            organizationID = organizationDetailsRowsAll.head.organizationID,
            organizationUserID = organizationUserRowsAll.head.organizationUserID,
            userID = userDetailsRow.userID,
            userRole = OrganizationUserRole.Owner,
            isArchived = false,
            createdAt = organizationUserRowsAll.head.createdAt,
            updatedAt = organizationUserRowsAll.head.updatedAt,
          )
        } yield ()
      }

      "fail with BadRequest ValidationError when the name is empty" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          organizationManagementOrganizationPostRequest = arbitrarySample[OrganizationManagementOrganizationPostRequest]
            .copy(name = OrganizationName.assume(""))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationManagementOrganizationPostResponse <- gatewayClient
            .organizationManagementOrganizationPost[smithy.ValidationError](
              organizationManagementOrganizationPostRequest
                .transformInto[smithy.OrganizationManagementOrganizationPostRequest],
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationPostResponse.code shouldBe StatusCode.BadRequest
          _ = organizationManagementOrganizationPostResponse.body.left.value shouldBe smithy
            .ValidationError(invalidFields = List(smithy.InvalidField(path = "/name")))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )
          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationDetailsRowsAll should have size 0
          _ = organizationUserRowsAll shouldBe empty

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0
        } yield ()
      }

      "fail with a Conflict and store nothing when another organization already has the slug" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            organizationManagementOrganizationPostRequest = arbitrarySample[
              OrganizationManagementOrganizationPostRequest
            ]
            existingOrganizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(slug = organizationManagementOrganizationPostRequest.slug)

            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(existingOrganizationDetailsRow)
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            organizationManagementOrganizationPostResponse <- gatewayClient
              .organizationManagementOrganizationPost[smithy.Conflict](
                organizationManagementOrganizationPostRequest
                  .transformInto[smithy.OrganizationManagementOrganizationPostRequest],
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPostResponse.code shouldBe StatusCode.Conflict
            _ = organizationManagementOrganizationPostResponse.body.left.value shouldBe smithy.Conflict(message =
              "An organization with the given slug already exists"
            )

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(existingOrganizationDetailsRow)
            _ = organizationUserRowsAll shouldBe empty

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }
    }

    "GET /organization-management/organization" should {
      "successfully return the organization and its current users in user ID order" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None, isArchived = false)
          userDetailsRowOwner = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(arbitrarySample[FullName]))
          userDetailsRowAdmin = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(arbitrarySample[FullName]))
          userDetailsRowUser = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(arbitrarySample[FullName]))
          userDetailsRowRemoved = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(arbitrarySample[FullName]))
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwner.userID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowAdmin.userID,
            userRole = OrganizationUserRole.Admin,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowUser.userID,
            userRole = OrganizationUserRole.User,
          )
          organizationUserRowRemoved = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowRemoved.userID,
            userRole = OrganizationUserRole.User,
            isArchived = true,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              List(userDetailsRowOwner, userDetailsRowAdmin, userDetailsRowUser, userDetailsRowRemoved),
              organizationDetailsRow,
              List(
                organizationUserRowOwner,
                organizationUserRowAdmin,
                organizationUserRowUser,
                organizationUserRowRemoved,
              ),
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowUser.userID)

          organizationManagementOrganizationGetResponse <- gatewayClient
            .organizationManagementOrganizationGet[smithy.InternalServerError](
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationGetResponse.code shouldBe StatusCode.Ok
          _ = organizationManagementOrganizationGetResponse.body.value shouldBe smithy
            .OrganizationManagementOrganizationGetResponse(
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
              logoUrl = None,
              users = List(
                (userDetailsRowOwner, smithy.OrganizationUserRole.Owner),
                (userDetailsRowAdmin, smithy.OrganizationUserRole.Admin),
                (userDetailsRowUser, smithy.OrganizationUserRole.User),
              ).map((userDetailsRow, organizationUserRole) =>
                smithy.OrganizationUser(
                  userID = userDetailsRow.userID.value,
                  fullName = userDetailsRow.fullName.fold("")(_.value),
                  email = userDetailsRow.email.value,
                  userRole = organizationUserRole,
                )
              ).sortBy(_.userID.toString),
            )
        } yield ()
      }

      "successfully leave out a current member who is archived" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None, isArchived = false)
          userDetailsRowOwner = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Owner Name")))
          userDetailsRowArchived = arbitrarySample[UserDetailsRow]
            .copy(
              onboardStage = OnboardStage.PhoneVerified,
              fullName = Some(FullName.assume("Archived Name")),
              isArchived = true,
            )
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwner.userID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowArchived.userID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              List(userDetailsRowOwner, userDetailsRowArchived),
              organizationDetailsRow,
              List(organizationUserRowOwner, organizationUserRowArchived),
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

          organizationManagementOrganizationGetResponse <- gatewayClient
            .organizationManagementOrganizationGet[smithy.InternalServerError](
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationGetResponse.code shouldBe StatusCode.Ok
          _ = organizationManagementOrganizationGetResponse.body.value.users shouldBe List(
            smithy.OrganizationUser(
              userID = userDetailsRowOwner.userID.value,
              fullName = "Owner Name",
              email = userDetailsRowOwner.email.value,
              userRole = smithy.OrganizationUserRole.Owner,
            )
          )
        } yield ()
      }

      "successfully return a logo link when the organization has a logo" in withContext { context =>
        import context.*

        for {
          organizationLogoImageAsset = arbitrarySample[OrganizationLogoImageAsset]
          organizationDetailsRow     = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = Some(organizationLogoImageAsset), isArchived = false)
          userDetailsRowOwner = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(arbitrarySample[FullName]))
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwner.userID,
            userRole = OrganizationUserRole.Owner,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRowOwner,
              organizationDetailsRow,
              organizationUserRowOwner,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

          organizationManagementOrganizationGetResponse <- gatewayClient
            .organizationManagementOrganizationGet[smithy.InternalServerError](
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationGetResponse.code shouldBe StatusCode.Ok
          _ = organizationManagementOrganizationGetResponse.body.value.logoUrl.value should include(
            organizationLogoImageAsset.value.imageNormalizedS3BucketKey.value
          )
          _ = organizationManagementOrganizationGetResponse.body.value.users.map(_.userID) shouldBe List(
            userDetailsRowOwner.userID.value
          )
        } yield ()
      }
    }

    "PUT /organization-management/organization" should {
      "successfully update the details and roles together, promoting a user and demoting an admin" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(vatID = Some(OrganizationVatID.assume("VatOriginal")), isArchived = false)
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userDetailsRowUserPromoted = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowUserPromoted = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowUserPromoted.userID,
              userRole = OrganizationUserRole.User,
            )
            userDetailsRowAdminDemoted = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowAdminDemoted = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowAdminDemoted.userID,
              userRole = OrganizationUserRole.Admin,
            )
            organizationNameUpdate  = OrganizationName.assume("name-updated")
            organizationVatIDUpdate = OrganizationVatID.assume("VatUpdated")

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowUserPromoted, userDetailsRowAdminDemoted),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowUserPromoted, organizationUserRowAdminDemoted),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.InternalServerError](
                smithy.OrganizationManagementOrganizationPutRequest(
                  name = Some(organizationNameUpdate.value),
                  vatID = Some(Nullable.Value(organizationVatIDUpdate.value)),
                  usersUpdate = List(
                    smithy.OrganizationUserUpdate(
                      organizationUserRowUserPromoted.userID.value,
                      smithy.OrganizationUserRole.Admin,
                    ),
                    smithy.OrganizationUserUpdate(
                      organizationUserRowAdminDemoted.userID.value,
                      smithy.OrganizationUserRole.User,
                    ),
                  ),
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.NoContent

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll.map(_.name) shouldBe List(organizationNameUpdate)
            _ = organizationDetailsRowsAll.map(_.vatID) shouldBe List(Some(organizationVatIDUpdate))
            _ = organizationUserRowsAll.map(organizationUserRow =>
              organizationUserRow.userID -> organizationUserRow.userRole
            ) should contain theSameElementsAs List(
              organizationUserRowOwner.userID        -> OrganizationUserRole.Owner,
              organizationUserRowUserPromoted.userID -> OrganizationUserRole.Admin,
              organizationUserRowAdminDemoted.userID -> OrganizationUserRole.User,
            )
          } yield ()
      }

      "successfully remove several users, and a user named in both lists is removed with no role change" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userDetailsRowAdminRemoved = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowAdminRemoved = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowAdminRemoved.userID,
              userRole = OrganizationUserRole.Admin,
            )
            userDetailsRowUserRemoved = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowUserRemoved = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowUserRemoved.userID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowAdminRemoved, userDetailsRowUserRemoved),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowAdminRemoved, organizationUserRowUserRemoved),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.InternalServerError](
                smithy.OrganizationManagementOrganizationPutRequest(
                  usersUpdate = List(
                    smithy.OrganizationUserUpdate(
                      organizationUserRowUserRemoved.userID.value,
                      smithy.OrganizationUserRole.Admin,
                    )
                  ),
                  usersArchive =
                    List(organizationUserRowAdminRemoved.userID.value, organizationUserRowUserRemoved.userID.value),
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.NoContent

            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationUserRowsAll.map(organizationUserRow =>
              (organizationUserRow.userID, organizationUserRow.userRole, organizationUserRow.isArchived)
            ) should contain theSameElementsAs List(
              (organizationUserRowOwner.userID, OrganizationUserRole.Owner, false),
              (organizationUserRowAdminRemoved.userID, OrganizationUserRole.Admin, true),
              (organizationUserRowUserRemoved.userID, OrganizationUserRole.User, true),
            )
          } yield ()
      }

      "successfully clear the VAT ID sent as null, keeping the other details" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(vatID = Some(OrganizationVatID.assume("VatOriginal")), isArchived = false)
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwner.userID,
            userRole = OrganizationUserRole.Owner,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              List(userDetailsRowOwner),
              organizationDetailsRow,
              List(organizationUserRowOwner),
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

          organizationManagementOrganizationPutResponse <- gatewayClient
            .organizationManagementOrganizationPut[smithy.InternalServerError](
              smithy.OrganizationManagementOrganizationPutRequest(vatID = Some(Nullable.Null)),
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.NoContent

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(
            organizationDetailsRow.copy(vatID = None, updatedAt = organizationDetailsRowsAll.head.updatedAt)
          )
        } yield ()
      }

      "fail with a BadRequest ValidationError when the removal list names the requesting user" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRowOwner,
                organizationDetailsRow,
                organizationUserRowOwner,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.ValidationError](
                smithy.OrganizationManagementOrganizationPutRequest(usersArchive =
                  List(arbitrarySample[UserID].value, arbitrarySample[UserID].value, userDetailsRowOwner.userID.value)
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.BadRequest
            _ = organizationManagementOrganizationPutResponse.body.left.value shouldBe smithy
              .ValidationError(invalidFields = List(smithy.InvalidField(path = "/usersArchive/2")))

            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationUserRowsAll shouldBe List(organizationUserRowOwner)
          } yield ()
      }

      "fail with a Forbidden and change no membership when the role list names a current member who is archived" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None, isArchived = false)
            userDetailsRowOwner = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Owner Name")))
            userDetailsRowArchived = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = OnboardStage.PhoneVerified,
                fullName = Some(FullName.assume("Archived Name")),
                isArchived = true,
              )
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowArchived.userID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowArchived),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowArchived),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.Forbidden](
                smithy.OrganizationManagementOrganizationPutRequest(
                  usersUpdate = List(
                    smithy.OrganizationUserUpdate(
                      organizationUserRowArchived.userID.value,
                      smithy.OrganizationUserRole.Admin,
                    )
                  )
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.Forbidden
            _ = organizationManagementOrganizationPutResponse.body.left.value shouldBe smithy.Forbidden()

            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowArchived,
            )
          } yield ()
      }

      "fail with a Forbidden and change no membership when the removal list names a current member who is archived" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None, isArchived = false)
            userDetailsRowOwner = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Owner Name")))
            userDetailsRowArchived = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = OnboardStage.PhoneVerified,
                fullName = Some(FullName.assume("Archived Name")),
                isArchived = true,
              )
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowArchived.userID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowArchived),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowArchived),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.Forbidden](
                smithy.OrganizationManagementOrganizationPutRequest(
                  usersArchive = List(organizationUserRowArchived.userID.value)
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.Forbidden
            _ = organizationManagementOrganizationPutResponse.body.left.value shouldBe smithy.Forbidden()

            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowArchived,
            )
          } yield ()
      }

      "fail with a Forbidden and change nothing when the removal list names a user outside the organization" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None, isArchived = false)
            userDetailsRowOwner = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Owner Name")))
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userDetailsRowOutside = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Outside Name")))

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowOutside),
                organizationDetailsRow,
                List(organizationUserRowOwner),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.Forbidden](
                smithy.OrganizationManagementOrganizationPutRequest(
                  name = Some("name-updated"),
                  usersArchive = List(userDetailsRowOutside.userID.value),
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.Forbidden
            _ = organizationManagementOrganizationPutResponse.body.left.value shouldBe smithy.Forbidden()

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )
            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll should contain theSameElementsAs List(organizationUserRowOwner)
            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRowOwner, userDetailsRowOutside)
          } yield ()
      }

      "fail with a Forbidden and change nothing when the removal list names a user who was already removed" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None, isArchived = false)
            userDetailsRowOwner = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Owner Name")))
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userDetailsRowRemoved = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Removed Name")))
            organizationUserRowRemoved = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowRemoved.userID,
              userRole = OrganizationUserRole.User,
              isArchived = true,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowRemoved),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowRemoved),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.Forbidden](
                smithy.OrganizationManagementOrganizationPutRequest(
                  name = Some("name-updated"),
                  usersArchive = List(userDetailsRowRemoved.userID.value),
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.Forbidden
            _ = organizationManagementOrganizationPutResponse.body.left.value shouldBe smithy.Forbidden()

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )
            userDetailsRowsAll <- postgresClient.executeQuery(userManagementQueries.getAllUserDetailsTesting)

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowRemoved,
            )
            _ = userDetailsRowsAll should contain theSameElementsAs List(userDetailsRowOwner, userDetailsRowRemoved)
          } yield ()
      }

      "fail with a Forbidden and store neither details nor roles when an admin demotes another admin" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userDetailsRowAdmin      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowAdmin = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowAdmin.userID,
              userRole = OrganizationUserRole.Admin,
            )
            userDetailsRowAdminOther = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowAdminOther = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowAdminOther.userID,
              userRole = OrganizationUserRole.Admin,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowAdmin, userDetailsRowAdminOther),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowAdmin, organizationUserRowAdminOther),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowAdmin.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.Forbidden](
                smithy.OrganizationManagementOrganizationPutRequest(
                  name = Some("name-updated"),
                  usersUpdate = List(
                    smithy.OrganizationUserUpdate(
                      organizationUserRowAdminOther.userID.value,
                      smithy.OrganizationUserRole.User,
                    )
                  ),
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.Forbidden
            _ = organizationManagementOrganizationPutResponse.body.left.value shouldBe smithy.Forbidden()

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowAdmin,
              organizationUserRowAdminOther,
            )
          } yield ()
      }

      "fail with a Conflict and store no role change when another organization already has the slug" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"), isArchived = false)
            organizationDetailsRowOther =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-2"), isArchived = false)
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            userDetailsRowUser      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowUser.userID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOwner))
            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowUser))
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
            )
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowOther)
            )
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
            )
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationPutResponse <- gatewayClient
              .organizationManagementOrganizationPut[smithy.Conflict](
                smithy.OrganizationManagementOrganizationPutRequest(
                  slug = Some(organizationDetailsRowOther.slug.value),
                  usersUpdate = List(
                    smithy
                      .OrganizationUserUpdate(organizationUserRowUser.userID.value, smithy.OrganizationUserRole.Admin)
                  ),
                ),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.Conflict
            _ = organizationManagementOrganizationPutResponse.body.left.value shouldBe smithy.Conflict(message =
              "An organization with the given slug already exists"
            )

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll should contain theSameElementsAs List(
              organizationDetailsRow,
              organizationDetailsRowOther,
            )
            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowUser,
            )
          } yield ()
      }

      "fail with an InternalServerError on the next request of a user who was removed" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          userDetailsRowUser       = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwner.userID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowUser.userID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              List(userDetailsRowOwner, userDetailsRowUser),
              organizationDetailsRow,
              List(organizationUserRowOwner, organizationUserRowUser),
            )
          )

          accessJwtOwner <- jwtService.generateAccessToken(userDetailsRowOwner.userID)
          accessJwtUser  <- jwtService.generateAccessToken(userDetailsRowUser.userID)

          organizationManagementOrganizationPutResponse <- gatewayClient
            .organizationManagementOrganizationPut[smithy.InternalServerError](
              smithy.OrganizationManagementOrganizationPutRequest(usersArchive = List(userDetailsRowUser.userID.value)),
              Some(organizationDetailsRow.organizationID),
              Some(accessJwtOwner.accessToken),
            )

          _ = organizationManagementOrganizationPutResponse.code shouldBe StatusCode.NoContent

          organizationManagementOrganizationGetResponse <- gatewayClient
            .organizationManagementOrganizationGet[smithy.InternalServerError](
              Some(organizationDetailsRow.organizationID),
              Some(accessJwtUser.accessToken),
            )

          _ = organizationManagementOrganizationGetResponse.code shouldBe StatusCode.InternalServerError
          _ = organizationManagementOrganizationGetResponse.body.left.value shouldBe smithy.InternalServerError()
        } yield ()
      }
    }

    "GET /organization-management/organization/uniqueness" should {
      "successfully report the organization's own slug as free and another organization's slug as taken" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"), isArchived = false)
            organizationDetailsRowOther =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-2"), isArchived = false)
            userDetailsRowUser      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowUser.userID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowUser))
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
            )
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowOther)
            )
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowUser.userID)

            organizationManagementOrganizationUniquenessGetResponseOwn <- gatewayClient
              .organizationManagementOrganizationUniquenessGet[smithy.InternalServerError](
                Some(organizationDetailsRow.slug.value),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )
            organizationManagementOrganizationUniquenessGetResponseOther <- gatewayClient
              .organizationManagementOrganizationUniquenessGet[smithy.InternalServerError](
                Some(organizationDetailsRowOther.slug.value),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationUniquenessGetResponseOwn.code shouldBe StatusCode.Ok
            _ = organizationManagementOrganizationUniquenessGetResponseOwn.body.value shouldBe smithy
              .OrganizationManagementOrganizationUniquenessGetResponse(isSlugUnique = true)

            _ = organizationManagementOrganizationUniquenessGetResponseOther.code shouldBe StatusCode.Ok
            _ = organizationManagementOrganizationUniquenessGetResponseOther.body.value shouldBe smithy
              .OrganizationManagementOrganizationUniquenessGetResponse(isSlugUnique = false)
          } yield ()
      }

      "fail with a BadRequest ValidationError when the slug is missing" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow  = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          userDetailsRowUser      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowUser.userID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRowUser,
              organizationDetailsRow,
              organizationUserRowUser,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowUser.userID)

          organizationManagementOrganizationUniquenessGetResponse <- gatewayClient
            .organizationManagementOrganizationUniquenessGet[smithy.ValidationError](
              None,
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationUniquenessGetResponse.code shouldBe StatusCode.BadRequest
          _ = organizationManagementOrganizationUniquenessGetResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/slug"))
          )
        } yield ()
      }
    }

    "GET /organization-management/public/organization/uniqueness" should {
      "successfully report a taken and a free slug to a user who belongs to no organization" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"), isArchived = false)
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationManagementPublicOrganizationUniquenessGetResponseTaken <- gatewayClient
            .organizationManagementPublicOrganizationUniquenessGet[smithy.InternalServerError](
              Some(organizationDetailsRow.slug.value),
              Some(accessJwt.accessToken),
            )
          organizationManagementPublicOrganizationUniquenessGetResponseFree <- gatewayClient
            .organizationManagementPublicOrganizationUniquenessGet[smithy.InternalServerError](
              Some("slug-2"),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementPublicOrganizationUniquenessGetResponseTaken.code shouldBe StatusCode.Ok
          _ = organizationManagementPublicOrganizationUniquenessGetResponseTaken.body.value shouldBe smithy
            .OrganizationManagementPublicOrganizationUniquenessGetResponse(isSlugUnique = false)

          _ = organizationManagementPublicOrganizationUniquenessGetResponseFree.code shouldBe StatusCode.Ok
          _ = organizationManagementPublicOrganizationUniquenessGetResponseFree.body.value shouldBe smithy
            .OrganizationManagementPublicOrganizationUniquenessGetResponse(isSlugUnique = true)
        } yield ()
      }

      "fail with a BadRequest ValidationError when the slug has the wrong shape" in withContext { context =>
        import context.*

        for {
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationManagementPublicOrganizationUniquenessGetResponse <- gatewayClient
            .organizationManagementPublicOrganizationUniquenessGet[smithy.ValidationError](
              Some("Not A Slug"),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementPublicOrganizationUniquenessGetResponse.code shouldBe StatusCode.BadRequest
          _ = organizationManagementPublicOrganizationUniquenessGetResponse.body.left.value shouldBe smithy
            .ValidationError(invalidFields = List(smithy.InvalidField(path = "/slug")))
        } yield ()
      }
    }

    "PUT /organization-management/organization/owner" should {
      "successfully hand ownership over, making the previous owner an admin" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwner.userID,
            userRole = OrganizationUserRole.Owner,
          )
          userDetailsRowOwnerNew      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationUserRowOwnerNew = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwnerNew.userID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              List(userDetailsRowOwner, userDetailsRowOwnerNew),
              organizationDetailsRow,
              List(organizationUserRowOwner, organizationUserRowOwnerNew),
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

          organizationManagementOrganizationOwnerPutResponse <- gatewayClient
            .organizationManagementOrganizationOwnerPut[smithy.InternalServerError](
              smithy.OrganizationManagementOrganizationOwnerPutRequest(organizationUserRowOwnerNew.userID.value),
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationOwnerPutResponse.code shouldBe StatusCode.NoContent

          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationUserRowsAll.map(organizationUserRow =>
            organizationUserRow.userID -> organizationUserRow.userRole
          ) should contain theSameElementsAs List(
            organizationUserRowOwner.userID    -> OrganizationUserRole.Admin,
            organizationUserRowOwnerNew.userID -> OrganizationUserRole.Owner,
          )
        } yield ()
      }

      "fail with a BadRequest ValidationError when the owner names themselves" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowOwner.userID,
            userRole = OrganizationUserRole.Owner,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRowOwner,
              organizationDetailsRow,
              organizationUserRowOwner,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

          organizationManagementOrganizationOwnerPutResponse <- gatewayClient
            .organizationManagementOrganizationOwnerPut[smithy.ValidationError](
              smithy.OrganizationManagementOrganizationOwnerPutRequest(userDetailsRowOwner.userID.value),
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationOwnerPutResponse.code shouldBe StatusCode.BadRequest
          _ = organizationManagementOrganizationOwnerPutResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/userID"))
          )

          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationUserRowsAll shouldBe List(organizationUserRowOwner)
        } yield ()
      }

      "fail with a Forbidden and change nothing when the named user is not a current user of the organization" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.User,
              isArchived = true,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowArchived),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationOwnerPutResponse <- gatewayClient
              .organizationManagementOrganizationOwnerPut[smithy.Forbidden](
                smithy.OrganizationManagementOrganizationOwnerPutRequest(organizationUserRowArchived.userID.value),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationOwnerPutResponse.code shouldBe StatusCode.Forbidden
            _ = organizationManagementOrganizationOwnerPutResponse.body.left.value shouldBe smithy.Forbidden()

            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowArchived,
            )
          } yield ()
      }

      "fail with a Forbidden and change nothing when the named user is a current member who is archived" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None, isArchived = false)
            userDetailsRowOwner = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = OnboardStage.PhoneVerified, fullName = Some(FullName.assume("Owner Name")))
            userDetailsRowArchived = arbitrarySample[UserDetailsRow]
              .copy(
                onboardStage = OnboardStage.PhoneVerified,
                fullName = Some(FullName.assume("Archived Name")),
                isArchived = true,
              )
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowArchived.userID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowOwner, userDetailsRowArchived),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowArchived),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationOwnerPutResponse <- gatewayClient
              .organizationManagementOrganizationOwnerPut[smithy.Forbidden](
                smithy.OrganizationManagementOrganizationOwnerPutRequest(organizationUserRowArchived.userID.value),
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationOwnerPutResponse.code shouldBe StatusCode.Forbidden
            _ = organizationManagementOrganizationOwnerPutResponse.body.left.value shouldBe smithy.Forbidden()

            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowArchived,
            )
          } yield ()
      }
    }

    "PUT /organization-management/organization/user/leave" should {
      "successfully leave the organization as an admin or a user" in withContext { context =>
        import context.*

        for {
          organizationUserRoleLeaving <- Random
            .shuffle(OrganizationUserRole.values.toList.filterNot(_ == OrganizationUserRole.Owner))
            .map(_.head)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          userDetailsRowLeaving    = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowLeaving = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRowLeaving.userID,
            userRole = organizationUserRoleLeaving,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              List(userDetailsRowLeaving),
              organizationDetailsRow,
              List(organizationUserRowOwner, organizationUserRowLeaving),
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRowLeaving.userID)

          organizationManagementOrganizationUserLeavePutResponse <- gatewayClient
            .organizationManagementOrganizationUserLeavePut[smithy.InternalServerError](
              Some(organizationDetailsRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementOrganizationUserLeavePutResponse.code shouldBe StatusCode.NoContent

          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationUserRowsAll.map(organizationUserRow =>
            organizationUserRow.userID -> organizationUserRow.isArchived
          ) should contain theSameElementsAs List(
            organizationUserRowOwner.userID   -> false,
            organizationUserRowLeaving.userID -> true,
          )
        } yield ()
      }
    }

    "PUT /organization-management/organization/archive" should {
      "successfully archive the organization as its owner, leaving every membership unchanged" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            userDetailsRowOwner      = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRowOwner,
                organizationDetailsRow,
                organizationUserRowOwner,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

            organizationManagementOrganizationArchivePutResponse <- gatewayClient
              .organizationManagementOrganizationArchivePut[smithy.InternalServerError](
                Some(organizationDetailsRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementOrganizationArchivePutResponse.code shouldBe StatusCode.NoContent

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll.map(_.isArchived) shouldBe List(true)
            _ = organizationUserRowsAll shouldBe List(organizationUserRowOwner)
          } yield ()
      }
    }

    "middleware" should {
      "fail with a BadRequest when the organization id header is missing on every organization-scoped endpoint" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
              userRole = OrganizationUserRole.Owner,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
            organizationManagementOrganizationOwnerPutRequest =
              smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
            organizationSlug = arbitrarySample[OrganizationSlug]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementOrganizationGet[smithy.BadRequest](
                  None,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationPut[smithy.BadRequest](
                  organizationManagementOrganizationPutRequest,
                  None,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.BadRequest](
                  Some(organizationSlug.value),
                  None,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationOwnerPut[smithy.BadRequest](
                  organizationManagementOrganizationOwnerPutRequest,
                  None,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.BadRequest](
                  None,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationArchivePut[smithy.BadRequest](
                  None,
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(6)(StatusCode.BadRequest)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(6)(Some(smithy.BadRequest()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll shouldBe List(organizationUserRow)
          } yield ()
      }

      "fail with an Unauthorized when the access token is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationID                                = arbitrarySample[OrganizationID]
          organizationManagementOrganizationPostRequest = arbitrarySample[OrganizationManagementOrganizationPostRequest]
            .transformInto[smithy.OrganizationManagementOrganizationPostRequest]
          organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
          organizationManagementOrganizationOwnerPutRequest =
            smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
          organizationSlug = arbitrarySample[OrganizationSlug]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.organizationManagementOrganizationPost[smithy.Unauthorized](
                organizationManagementOrganizationPostRequest,
                None,
              ),
              gatewayClient.organizationManagementOrganizationGet[smithy.Unauthorized](
                Some(organizationID),
                None,
              ),
              gatewayClient.organizationManagementOrganizationPut[smithy.Unauthorized](
                organizationManagementOrganizationPutRequest,
                Some(organizationID),
                None,
              ),
              gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.Unauthorized](
                Some(organizationSlug.value),
                Some(organizationID),
                None,
              ),
              gatewayClient.organizationManagementPublicOrganizationUniquenessGet[smithy.Unauthorized](
                Some(organizationSlug.value),
                None,
              ),
              gatewayClient.organizationManagementOrganizationOwnerPut[smithy.Unauthorized](
                organizationManagementOrganizationOwnerPutRequest,
                Some(organizationID),
                None,
              ),
              gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.Unauthorized](
                Some(organizationID),
                None,
              ),
              gatewayClient.organizationManagementOrganizationArchivePut[smithy.Unauthorized](
                Some(organizationID),
                None,
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )
          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe empty
          _ = organizationUserRowsAll shouldBe empty

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0
        } yield ()
      }

      "fail with an Unauthorized when the access token is invalid on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationID                                = arbitrarySample[OrganizationID]
          organizationManagementOrganizationPostRequest = arbitrarySample[OrganizationManagementOrganizationPostRequest]
            .transformInto[smithy.OrganizationManagementOrganizationPostRequest]
          organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
          organizationManagementOrganizationOwnerPutRequest =
            smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
          organizationSlug = arbitrarySample[OrganizationSlug]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.organizationManagementOrganizationPost[smithy.Unauthorized](
                organizationManagementOrganizationPostRequest,
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.organizationManagementOrganizationGet[smithy.Unauthorized](
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.organizationManagementOrganizationPut[smithy.Unauthorized](
                organizationManagementOrganizationPutRequest,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.Unauthorized](
                Some(organizationSlug.value),
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.organizationManagementPublicOrganizationUniquenessGet[smithy.Unauthorized](
                Some(organizationSlug.value),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.organizationManagementOrganizationOwnerPut[smithy.Unauthorized](
                organizationManagementOrganizationOwnerPutRequest,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.Unauthorized](
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.organizationManagementOrganizationArchivePut[smithy.Unauthorized](
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )
          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe empty
          _ = organizationUserRowsAll shouldBe empty

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0
        } yield ()
      }

      "fail with a Forbidden when the user is not in a completed onboard stage on every endpoint" in withContext {
        context =>
          import context.*

          for {
            onboardStageInvalid <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.completedStages)
              .map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStageInvalid)

            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
              userRole = OrganizationUserRole.Owner,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            organizationManagementOrganizationPostRequest = arbitrarySample[
              OrganizationManagementOrganizationPostRequest
            ]
              .transformInto[smithy.OrganizationManagementOrganizationPostRequest]
            organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
            organizationManagementOrganizationOwnerPutRequest =
              smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
            organizationSlug = arbitrarySample[OrganizationSlug]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementOrganizationPost[smithy.Forbidden](
                  organizationManagementOrganizationPostRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationGet[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationPut[smithy.Forbidden](
                  organizationManagementOrganizationPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.Forbidden](
                  Some(organizationSlug.value),
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementPublicOrganizationUniquenessGet[smithy.Forbidden](
                  Some(organizationSlug.value),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationOwnerPut[smithy.Forbidden](
                  organizationManagementOrganizationOwnerPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationArchivePut[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Forbidden()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll shouldBe List(organizationUserRow)

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with a Forbidden when the organization user role is not allowed on every endpoint that limits roles" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow                = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            userDetailsRowsByOrganizationUserRole = OrganizationUserRole.values.toList
              .map(organizationUserRole =>
                organizationUserRole -> arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)
              )
              .toMap
            organizationUserRows = userDetailsRowsByOrganizationUserRole.toList.map(
              (organizationUserRole, userDetailsRow) =>
                arbitrarySample[OrganizationUserRow].copy(
                  organizationID = organizationDetailsRow.organizationID,
                  userID = userDetailsRow.userID,
                  userRole = organizationUserRole,
                )
            )

            _ <- ZIO.foreachDiscard(userDetailsRowsByOrganizationUserRole.values)(userDetailsRow =>
              postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            )
            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
            )
            _ <- ZIO.foreachDiscard(organizationUserRows)(organizationUserRow =>
              postgresClient.executeQuery(organizationManagementQueries.insertOrganizationUserRow(organizationUserRow))
            )

            organizationUserRolePut <- Random
              .shuffle(
                OrganizationUserRole.values.toList diff List(OrganizationUserRole.Owner, OrganizationUserRole.Admin)
              )
              .map(_.head)
            organizationUserRoleOwnerPut <- Random
              .shuffle(OrganizationUserRole.values.toList diff List(OrganizationUserRole.Owner))
              .map(_.head)
            organizationUserRoleUserLeavePut <- Random
              .shuffle(
                OrganizationUserRole.values.toList diff List(OrganizationUserRole.Admin, OrganizationUserRole.User)
              )
              .map(_.head)
            organizationUserRoleArchivePut <- Random
              .shuffle(OrganizationUserRole.values.toList diff List(OrganizationUserRole.Owner))
              .map(_.head)
            organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
            organizationManagementOrganizationOwnerPutRequest =
              smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)

            accessJwtPut <- jwtService.generateAccessToken(
              userDetailsRowsByOrganizationUserRole(organizationUserRolePut).userID
            )
            accessJwtOwnerPut <- jwtService.generateAccessToken(
              userDetailsRowsByOrganizationUserRole(organizationUserRoleOwnerPut).userID
            )
            accessJwtUserLeavePut <- jwtService.generateAccessToken(
              userDetailsRowsByOrganizationUserRole(organizationUserRoleUserLeavePut).userID
            )
            accessJwtArchivePut <- jwtService.generateAccessToken(
              userDetailsRowsByOrganizationUserRole(organizationUserRoleArchivePut).userID
            )

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementOrganizationPut[smithy.Forbidden](
                  organizationManagementOrganizationPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtPut.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationOwnerPut[smithy.Forbidden](
                  organizationManagementOrganizationOwnerPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtOwnerPut.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtUserLeavePut.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationArchivePut[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtArchivePut.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(4)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(4)(Some(smithy.Forbidden()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll should contain theSameElementsAs organizationUserRows
          } yield ()
      }

      "fail with an InternalServerError when the user details do not exist on every endpoint" in withContext {
        context =>
          import context.*

          for {
            userID                                        = arbitrarySample[UserID]
            organizationID                                = arbitrarySample[OrganizationID]
            organizationManagementOrganizationPostRequest = arbitrarySample[
              OrganizationManagementOrganizationPostRequest
            ]
              .transformInto[smithy.OrganizationManagementOrganizationPostRequest]
            organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
            organizationManagementOrganizationOwnerPutRequest =
              smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
            organizationSlug = arbitrarySample[OrganizationSlug]

            accessJwt <- jwtService.generateAccessToken(userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementOrganizationPost[smithy.InternalServerError](
                  organizationManagementOrganizationPostRequest,
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationGet[smithy.InternalServerError](
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationPut[smithy.InternalServerError](
                  organizationManagementOrganizationPutRequest,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.InternalServerError](
                  Some(organizationSlug.value),
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementPublicOrganizationUniquenessGet[smithy.InternalServerError](
                  Some(organizationSlug.value),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationOwnerPut[smithy.InternalServerError](
                  organizationManagementOrganizationOwnerPutRequest,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.InternalServerError](
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationArchivePut[smithy.InternalServerError](
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.InternalServerError()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe empty
            _ = organizationUserRowsAll shouldBe empty

            mailHogResponse <- mailHogClient.readInbox()

            _ = mailHogResponse.total shouldBe 0
          } yield ()
      }

      "fail with an InternalServerError when the user is archived on every endpoint" in withContext { context =>
        import context.*

        for {
          userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(
            onboardStage = OnboardStage.PhoneVerified,
            isArchived = true,
          )
          userID                                        = userDetailsRowArchived.userID
          organizationID                                = arbitrarySample[OrganizationID]
          organizationManagementOrganizationPostRequest = arbitrarySample[
            OrganizationManagementOrganizationPostRequest
          ]
            .transformInto[smithy.OrganizationManagementOrganizationPostRequest]
          organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
          organizationManagementOrganizationOwnerPutRequest =
            smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
          organizationSlug = arbitrarySample[OrganizationSlug]

          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationID, isArchived = false)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
            .copy(organizationID = organizationID, userID = userID, userRole = OrganizationUserRole.Owner)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))
          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
            } yield ()
          )

          accessJwt <- jwtService.generateAccessToken(userID)

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.organizationManagementOrganizationPost[smithy.InternalServerError](
                organizationManagementOrganizationPostRequest,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.organizationManagementOrganizationGet[smithy.InternalServerError](
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.organizationManagementOrganizationPut[smithy.InternalServerError](
                organizationManagementOrganizationPutRequest,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.InternalServerError](
                Some(organizationSlug.value),
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.organizationManagementPublicOrganizationUniquenessGet[smithy.InternalServerError](
                Some(organizationSlug.value),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.organizationManagementOrganizationOwnerPut[smithy.InternalServerError](
                organizationManagementOrganizationOwnerPutRequest,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.InternalServerError](
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.organizationManagementOrganizationArchivePut[smithy.InternalServerError](
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.InternalServerError)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.InternalServerError()))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )
          organizationUserRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationUserRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
          _ = organizationUserRowsAll shouldBe List(organizationUserRowOwner)

          mailHogResponse <- mailHogClient.readInbox()

          _ = mailHogResponse.total shouldBe 0
        } yield ()
      }

      "fail with an InternalServerError when the user does not belong to the organization on every organization-scoped endpoint" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow      = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)
            userDetailsRowOwner = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRow, userDetailsRowOwner),
                organizationDetailsRow,
                List(organizationUserRow),
              )
            )

            organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
            organizationManagementOrganizationOwnerPutRequest =
              smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
            organizationSlug = arbitrarySample[OrganizationSlug]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementOrganizationGet[smithy.InternalServerError](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationPut[smithy.InternalServerError](
                  organizationManagementOrganizationPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.InternalServerError](
                  Some(organizationSlug.value),
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationOwnerPut[smithy.InternalServerError](
                  organizationManagementOrganizationOwnerPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.InternalServerError](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationArchivePut[smithy.InternalServerError](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(6)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(6)(Some(smithy.InternalServerError()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll shouldBe List(organizationUserRow)
          } yield ()
      }

      "fail with a Forbidden when the organization is archived on every organization-scoped endpoint" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRowUser  = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)
            userDetailsRowOwner = arbitrarySample[UserDetailsRow].copy(onboardStage = OnboardStage.PhoneVerified)

            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow].copy(isArchived = true)
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRowUser.userID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                List(userDetailsRowUser, userDetailsRowOwner),
                organizationDetailsRow,
                List(organizationUserRowOwner, organizationUserRowUser),
              )
            )

            organizationManagementOrganizationPutRequest      = smithy.OrganizationManagementOrganizationPutRequest()
            organizationManagementOrganizationOwnerPutRequest =
              smithy.OrganizationManagementOrganizationOwnerPutRequest(arbitrarySample[UserID].value)
            organizationSlug = arbitrarySample[OrganizationSlug]

            accessJwtOwner <- jwtService.generateAccessToken(userDetailsRowOwner.userID)
            accessJwtUser  <- jwtService.generateAccessToken(userDetailsRowUser.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementOrganizationGet[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtUser.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationPut[smithy.Forbidden](
                  organizationManagementOrganizationPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtOwner.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUniquenessGet[smithy.Forbidden](
                  Some(organizationSlug.value),
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtUser.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationOwnerPut[smithy.Forbidden](
                  organizationManagementOrganizationOwnerPutRequest,
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtOwner.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationUserLeavePut[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtUser.accessToken),
                ),
                gatewayClient.organizationManagementOrganizationArchivePut[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(accessJwtOwner.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(6)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(6)(Some(smithy.Forbidden()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )
            organizationUserRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationUserRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowUser,
            )
          } yield ()
      }
    }
  }
}
