package io.mesazon.gateway.it

import com.dimafeng.testcontainers.ExposedService
import io.github.gaelrenoux.tranzactio.DbException
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.OrganizationManagementRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.OrganizationManagementQueries
import io.mesazon.gateway.repository.{findUniqueConstraintViolated, OrganizationManagementRepository}
import io.mesazon.gateway.utils.*
import io.mesazon.generator.IDGenerator
import io.mesazon.test.postgresql.*
import io.mesazon.test.postgresql.PostgreSQLTestClient.PostgreSQLTestClientConfig
import io.mesazon.testkit.base.*
import org.postgresql.util.{PSQLException, PSQLState}
import org.typelevel.doobie.implicits.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class OrganizationManagementRepositorySpec extends ZWordSpecBase, RepositoryArbitraries, DockerComposeBase {

  override def dockerComposeFile: String = "./src/test/resources/compose/repository.yaml"

  override def exposedServices: Set[ExposedService] = PostgreSQLTestClient.ExposedServices

  override def beforeAll(): Unit = {
    super.beforeAll()

    eventually {
      withContext { context =>
        import context.*

        for {
          tableExists <- postgresClient.checkIfTableExists(
            repositoryConfig.schema,
            repositoryConfig.organizationDetailsTable,
          )

          _ = tableExists shouldBe true
        } yield ()
      }
    }
  }

  override def beforeEach(): Unit = {
    super.beforeEach()

    eventually {
      withContext { context =>
        import context.*

        postgresClient.truncateTable(
          repositoryConfig.schema,
          repositoryConfig.organizationDetailsTable,
          repositoryConfig.organizationUserTable,
        )
      }
    }
  }

  "OrganizationManagementRepository" when {
    "getOrganization" should {
      "return the organization with its current memberships in user ID order" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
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
          organizationUserRowForeign =
            arbitrarySample[OrganizationUserRow].copy(userRole = OrganizationUserRole.Owner)
          organizationDetailsRowForeign =
            arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRowForeign.organizationID)

          _ = organizationUserRowForeign.organizationID shouldNot equal(organizationDetailsRow.organizationID)
          _ = organizationDetailsRowForeign.slug shouldNot equal(organizationDetailsRow.slug)

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowForeign)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowAdmin)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowForeign)
              } yield ()
            )

          organizationWithUsersRowOpt <- organizationManagementRepository
            .getOrganization(organizationDetailsRow.organizationID)

          _ = organizationWithUsersRowOpt shouldBe Some(
            OrganizationWithUsersRow(
              organizationDetailsRow = organizationDetailsRow,
              organizationUserRows = List(organizationUserRowOwner, organizationUserRowAdmin, organizationUserRowUser)
                .sortBy(_.userID.value.toString),
            )
          )
        } yield ()
      }

      "return the organization without its archived memberships" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
            isArchived = true,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
              } yield ()
            )

          organizationWithUsersRowOpt <- organizationManagementRepository
            .getOrganization(organizationDetailsRow.organizationID)

          _ = organizationWithUsersRowOpt shouldBe Some(
            OrganizationWithUsersRow(
              organizationDetailsRow = organizationDetailsRow,
              organizationUserRows = List(organizationUserRowOwner),
            )
          )
        } yield ()
      }

      "return the organization with no memberships when it has no current user" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow      = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            isArchived = true,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
              } yield ()
            )

          organizationWithUsersRowOpt <- organizationManagementRepository
            .getOrganization(organizationDetailsRow.organizationID)

          _ = organizationWithUsersRowOpt shouldBe Some(
            OrganizationWithUsersRow(organizationDetailsRow = organizationDetailsRow, organizationUserRows = Nil)
          )
        } yield ()
      }

      "return an archived organization with its archive flag set" in withContext { context =>
        import context.*

        for {
          organizationDetailsRowArchived = arbitrarySample[OrganizationDetailsRow].copy(isArchived = true)

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowArchived))

          organizationWithUsersRowOpt <- organizationManagementRepository
            .getOrganization(organizationDetailsRowArchived.organizationID)

          _ = organizationWithUsersRowOpt shouldBe Some(
            OrganizationWithUsersRow(
              organizationDetailsRow = organizationDetailsRowArchived,
              organizationUserRows = Nil,
            )
          )
        } yield ()
      }

      "return None when the organization does not exist" in withContext { context =>
        import context.*

        for {
          organizationID = arbitrarySample[OrganizationID]

          organizationWithUsersRowOpt <- organizationManagementRepository
            .getOrganization(organizationID)

          _ = organizationWithUsersRowOpt shouldBe None
        } yield ()
      }
    }

    "insertOrganization" should {
      "insert a non-archived organization and its creator as owner in one transaction and return the organization ID" in withContext {
        context =>
          import context.*

          for {
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            organizationUserID     = arbitrarySample[OrganizationUserID]
            userID                 = arbitrarySample[UserID]

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once(),
              (() => idGeneratorMock.generateID)
                .expects()
                .returningZIO(organizationDetailsRow.organizationID.value)
                .once(),
              (() => idGeneratorMock.generateID)
                .expects()
                .returningZIO(organizationUserID.value)
                .once(),
            )

            organizationID <- organizationManagementRepository
              .insertOrganization(
                userID = userID,
                name = organizationDetailsRow.name,
                slug = organizationDetailsRow.slug,
                tagline = organizationDetailsRow.tagline,
                emails = organizationDetailsRow.emails,
                phoneNumbers = organizationDetailsRow.phoneNumbers,
                organizationStage = organizationDetailsRow.organizationStage,
                addresses = organizationDetailsRow.addresses,
                registrationNumber = organizationDetailsRow.registrationNumber,
                taxID = organizationDetailsRow.taxID,
                vatID = organizationDetailsRow.vatID,
              )

            _ = organizationID shouldBe organizationDetailsRow.organizationID

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = organizationDetailsRowsAll should have size 1
            _ = organizationDetailsRowsAll.head shouldBe organizationDetailsRow.copy(
              logoImageAsset = None,
              isArchived = false,
              createdAt = CreatedAt(instantNow),
              updatedAt = UpdatedAt(instantNow),
            )
            _ = organizationUserRowsAll should have size 1
            _ = organizationUserRowsAll.head shouldBe OrganizationUserRow(
              organizationID = organizationDetailsRow.organizationID,
              organizationUserID = organizationUserID,
              userID = userID,
              userRole = OrganizationUserRole.Owner,
              isArchived = false,
              createdAt = CreatedAt(instantNow),
              updatedAt = UpdatedAt(instantNow),
            )
          } yield ()
      }

      "insert several organizations with the same owner" in withContext { context =>
        import context.*

        for {
          instantNow              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          instantNow1             = instantNow
          instantNow2             = instantNow.plusSeconds(10)
          organizationID1         = arbitrarySample[OrganizationID]
          organizationID2         = arbitrarySample[OrganizationID]
          organizationDetailsRow1 = arbitrarySample[OrganizationDetailsRow]
            .copy(
              organizationID = organizationID1,
              createdAt = CreatedAt(instantNow1),
              updatedAt = UpdatedAt(instantNow1),
            )
          organizationDetailsRow2 = arbitrarySample[OrganizationDetailsRow]
            .copy(
              organizationID = organizationID2,
              createdAt = CreatedAt(instantNow2),
              updatedAt = UpdatedAt(instantNow2),
            )
          organizationUserID1 = arbitrarySample[OrganizationUserID]
          organizationUserID2 = arbitrarySample[OrganizationUserID]
          userID              = arbitrarySample[UserID]

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow1)
              .once(),
            (() => idGeneratorMock.generateID)
              .expects()
              .returningZIO(organizationDetailsRow1.organizationID.value)
              .once(),
            (() => idGeneratorMock.generateID)
              .expects()
              .returningZIO(organizationUserID1.value)
              .once(),
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow2)
              .once(),
            (() => idGeneratorMock.generateID)
              .expects()
              .returningZIO(organizationDetailsRow2.organizationID.value)
              .once(),
            (() => idGeneratorMock.generateID)
              .expects()
              .returningZIO(organizationUserID2.value)
              .once(),
          )

          organizationIDInserted1 <- organizationManagementRepository
            .insertOrganization(
              userID = userID,
              name = organizationDetailsRow1.name,
              slug = organizationDetailsRow1.slug,
              tagline = organizationDetailsRow1.tagline,
              emails = organizationDetailsRow1.emails,
              phoneNumbers = organizationDetailsRow1.phoneNumbers,
              organizationStage = organizationDetailsRow1.organizationStage,
              addresses = organizationDetailsRow1.addresses,
              registrationNumber = organizationDetailsRow1.registrationNumber,
              taxID = organizationDetailsRow1.taxID,
              vatID = organizationDetailsRow1.vatID,
            )

          organizationIDInserted2 <- organizationManagementRepository
            .insertOrganization(
              userID = userID,
              name = organizationDetailsRow2.name,
              slug = organizationDetailsRow2.slug,
              tagline = organizationDetailsRow2.tagline,
              emails = organizationDetailsRow2.emails,
              phoneNumbers = organizationDetailsRow2.phoneNumbers,
              organizationStage = organizationDetailsRow2.organizationStage,
              addresses = organizationDetailsRow2.addresses,
              registrationNumber = organizationDetailsRow2.registrationNumber,
              taxID = organizationDetailsRow2.taxID,
              vatID = organizationDetailsRow2.vatID,
            )

          _ = organizationIDInserted1 shouldBe organizationID1
          _ = organizationIDInserted2 shouldBe organizationID2

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationDetailsRowsAll should have size 2
          _ = organizationDetailsRowsAll should contain theSameElementsAs List(
            organizationDetailsRow1.copy(
              logoImageAsset = None
            ),
            organizationDetailsRow2.copy(
              logoImageAsset = None
            ),
          )
          _ = organizationUserRowsAll should have size 2
          _ = organizationUserRowsAll should contain theSameElementsAs List(
            OrganizationUserRow(
              organizationID = organizationDetailsRow1.organizationID,
              organizationUserID = organizationUserID1,
              userID = userID,
              userRole = OrganizationUserRole.Owner,
              isArchived = false,
              createdAt = CreatedAt(instantNow1),
              updatedAt = UpdatedAt(instantNow1),
            ),
            OrganizationUserRow(
              organizationID = organizationDetailsRow2.organizationID,
              organizationUserID = organizationUserID2,
              userID = userID,
              userRole = OrganizationUserRole.Owner,
              isArchived = false,
              createdAt = CreatedAt(instantNow2),
              updatedAt = UpdatedAt(instantNow2),
            ),
          )
        } yield ()
      }

      "fail with a ConflictError when another organization already has the slug, storing neither the organization nor its owner" in withContext {
        context =>
          import context.*

          for {
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]

            _ <- postgresClient
              .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

            organizationIDNew     = arbitrarySample[OrganizationID]
            organizationUserIDNew = arbitrarySample[OrganizationUserID]
            userID                = arbitrarySample[UserID]

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once(),
              (() => idGeneratorMock.generateID)
                .expects()
                .returningZIO(organizationIDNew.value)
                .once(),
              (() => idGeneratorMock.generateID)
                .expects()
                .returningZIO(organizationUserIDNew.value)
                .once(),
            )

            insertOrganizationResult <- organizationManagementRepository
              .insertOrganization(
                userID = userID,
                name = organizationDetailsRow.name,
                slug = organizationDetailsRow.slug,
                tagline = organizationDetailsRow.tagline,
                emails = organizationDetailsRow.emails,
                phoneNumbers = organizationDetailsRow.phoneNumbers,
                organizationStage = organizationDetailsRow.organizationStage,
                addresses = organizationDetailsRow.addresses,
                registrationNumber = organizationDetailsRow.registrationNumber,
                taxID = organizationDetailsRow.taxID,
                vatID = organizationDetailsRow.vatID,
              )
              .either
            serviceError = insertOrganizationResult.left.value

            _ = serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]
            _ = serviceError.message shouldBe "An organization with the given slug already exists"
            _ = serviceError.underlying.value shouldBe a[DbException]

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = organizationDetailsRowsAll should have size 1
            _ = organizationDetailsRowsAll.head shouldBe organizationDetailsRow
            _ = organizationUserRowsAll shouldBe empty
          } yield ()
      }
    }

    "updateOrganization" should {
      "update the details sent, clear the optional details sent empty and keep the details left out" in withContext {
        context =>
          import context.*

          for {
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]

            _ <- postgresClient
              .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

            nameOptUpdate               = arbitrarySample[Option[OrganizationName]]
            slugOptUpdate               = arbitrarySample[Option[OrganizationSlug]]
            taglineOptUpdate            = arbitrarySample[Option[Option[OrganizationTagline]]]
            emailsOptUpdate             = arbitrarySample[Option[List[OrganizationEmailEntry]]]
            phoneNumbersOptUpdate       = arbitrarySample[Option[List[OrganizationPhoneNumberEntry]]]
            organizationStageOptUpdate  = arbitrarySample[Option[OrganizationStage]]
            addressesOptUpdate          = arbitrarySample[Option[List[OrganizationAddressEntry]]]
            registrationNumberOptUpdate = arbitrarySample[Option[Option[OrganizationRegistrationNumber]]]
            taxIDOptUpdate              = arbitrarySample[Option[Option[OrganizationTaxID]]]
            vatIDOptUpdate              = arbitrarySample[Option[Option[OrganizationVatID]]]
            logoImageAssetOptUpdate     = arbitrarySample[Option[OrganizationLogoImageAsset]]

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            _ <- organizationManagementRepository
              .updateOrganization(
                organizationID = organizationDetailsRow.organizationID,
                organizationStageOptUpdate = organizationStageOptUpdate,
                nameOptUpdate = nameOptUpdate,
                slugOptUpdate = slugOptUpdate,
                taglineOptUpdate = taglineOptUpdate,
                emailsOptUpdate = emailsOptUpdate,
                phoneNumbersOptUpdate = phoneNumbersOptUpdate,
                addressesOptUpdate = addressesOptUpdate,
                registrationNumberOptUpdate = registrationNumberOptUpdate,
                taxIDOptUpdate = taxIDOptUpdate,
                vatIDOptUpdate = vatIDOptUpdate,
                logoImageAssetOptUpdate = logoImageAssetOptUpdate,
                organizationUserUpdateInputs = Nil,
                organizationUserArchiveInputs = Nil,
              )

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)

            _ = organizationDetailsRowsAll shouldBe List(
              organizationDetailsRow.copy(
                name = nameOptUpdate.getOrElse(organizationDetailsRow.name),
                slug = slugOptUpdate.getOrElse(organizationDetailsRow.slug),
                tagline = taglineOptUpdate.getOrElse(organizationDetailsRow.tagline),
                emails = emailsOptUpdate.getOrElse(organizationDetailsRow.emails),
                phoneNumbers = phoneNumbersOptUpdate.getOrElse(organizationDetailsRow.phoneNumbers),
                organizationStage = organizationStageOptUpdate.getOrElse(organizationDetailsRow.organizationStage),
                addresses = addressesOptUpdate.getOrElse(organizationDetailsRow.addresses),
                registrationNumber = registrationNumberOptUpdate.getOrElse(organizationDetailsRow.registrationNumber),
                taxID = taxIDOptUpdate.getOrElse(organizationDetailsRow.taxID),
                vatID = vatIDOptUpdate.getOrElse(organizationDetailsRow.vatID),
                logoImageAsset = logoImageAssetOptUpdate.orElse(organizationDetailsRow.logoImageAsset),
                updatedAt = UpdatedAt(instantNow),
              )
            )
          } yield ()
      }

      "clear the tagline, registration number, tax ID and VAT ID when they are sent empty" in withContext { context =>
        import context.*

        for {
          instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(
            tagline = Some(arbitrarySample[OrganizationTagline]),
            registrationNumber = Some(arbitrarySample[OrganizationRegistrationNumber]),
            taxID = Some(arbitrarySample[OrganizationTaxID]),
            vatID = Some(arbitrarySample[OrganizationVatID]),
          )

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRow.organizationID,
              taglineOptUpdate = Some(None),
              registrationNumberOptUpdate = Some(None),
              taxIDOptUpdate = Some(None),
              vatIDOptUpdate = Some(None),
              organizationUserUpdateInputs = Nil,
              organizationUserArchiveInputs = Nil,
            )

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(
            organizationDetailsRow.copy(
              tagline = None,
              registrationNumber = None,
              taxID = None,
              vatID = None,
              updatedAt = UpdatedAt(instantNow),
            )
          )
        } yield ()
      }

      "clear the emails, phone numbers and addresses when they are sent as empty lists" in withContext { context =>
        import context.*

        for {
          instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRow.organizationID,
              emailsOptUpdate = Some(Nil),
              phoneNumbersOptUpdate = Some(Nil),
              addressesOptUpdate = Some(Nil),
              organizationUserUpdateInputs = Nil,
              organizationUserArchiveInputs = Nil,
            )

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(
            organizationDetailsRow.copy(
              emails = Nil,
              phoneNumbers = Nil,
              addresses = Nil,
              updatedAt = UpdatedAt(instantNow),
            )
          )
        } yield ()
      }

      "update the organization when its own current slug is sent again" in withContext { context =>
        import context.*

        for {
          instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRow.organizationID,
              slugOptUpdate = Some(organizationDetailsRow.slug),
              organizationUserUpdateInputs = Nil,
              organizationUserArchiveInputs = Nil,
            )

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow.copy(updatedAt = UpdatedAt(instantNow)))
        } yield ()
      }

      "update the details and every changed role in one transaction with one timestamp" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowUserPromoted = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
          )
          organizationUserRowAdminDemoted = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Admin,
          )
          organizationUserRowUserUnnamed = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
          )
          organizationNameUpdate = arbitrarySample[OrganizationName]

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUserPromoted)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowAdminDemoted)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUserUnnamed)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRow.organizationID,
              nameOptUpdate = Some(organizationNameUpdate),
              organizationUserUpdateInputs = List(
                OrganizationUserUpdateInput(organizationUserRowUserPromoted.userID, OrganizationUserRole.Admin),
                OrganizationUserUpdateInput(organizationUserRowAdminDemoted.userID, OrganizationUserRole.User),
              ),
              organizationUserArchiveInputs = Nil,
            )

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(
            organizationDetailsRow.copy(name = organizationNameUpdate, updatedAt = UpdatedAt(instantNow))
          )

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowUserPromoted
              .copy(userRole = OrganizationUserRole.Admin, updatedAt = UpdatedAt(instantNow)),
            organizationUserRowAdminDemoted
              .copy(userRole = OrganizationUserRole.User, updatedAt = UpdatedAt(instantNow)),
            organizationUserRowUserUnnamed,
          )
        } yield ()
      }

      "leave a user who already holds the requested role unchanged" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowAdmin = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Admin,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowAdmin)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRow.organizationID,
              organizationUserUpdateInputs =
                List(OrganizationUserUpdateInput(organizationUserRowAdmin.userID, OrganizationUserRole.Admin)),
              organizationUserArchiveInputs = Nil,
            )

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowAdmin,
          )
        } yield ()
      }

      "archive every named current user and skip users outside the organization or already removed" in withContext {
        context =>
          import context.*

          for {
            instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowAdminRemoved = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Admin,
            )
            organizationUserRowUserRemoved = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.User,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.User,
              isArchived = true,
            )
            userIDOutsideOrganization = arbitrarySample[UserID]

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowAdminRemoved)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUserRemoved)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
                } yield ()
              )

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            _ <- organizationManagementRepository
              .updateOrganization(
                organizationID = organizationDetailsRow.organizationID,
                organizationUserUpdateInputs = Nil,
                organizationUserArchiveInputs = List(
                  OrganizationUserArchiveInput(organizationUserRowAdminRemoved.userID),
                  OrganizationUserArchiveInput(userIDOutsideOrganization),
                  OrganizationUserArchiveInput(organizationUserRowUserRemoved.userID),
                  OrganizationUserArchiveInput(organizationUserRowArchived.userID),
                ),
              )

            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowAdminRemoved.copy(isArchived = true, updatedAt = UpdatedAt(instantNow)),
              organizationUserRowUserRemoved.copy(isArchived = true, updatedAt = UpdatedAt(instantNow)),
              organizationUserRowArchived,
            )
          } yield ()
      }

      "leave the owner untouched when a role change and a removal name the owner" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRow.organizationID,
              organizationUserUpdateInputs = List(
                OrganizationUserUpdateInput(organizationUserRowOwner.userID, OrganizationUserRole.Admin),
                OrganizationUserUpdateInput(organizationUserRowUser.userID, OrganizationUserRole.Admin),
              ),
              organizationUserArchiveInputs = List(OrganizationUserArchiveInput(organizationUserRowOwner.userID)),
            )

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowUser.copy(userRole = OrganizationUserRole.Admin, updatedAt = UpdatedAt(instantNow)),
          )
        } yield ()
      }

      "leave an archived membership untouched by a role change and a removal" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
            isArchived = true,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRow.organizationID,
              organizationUserUpdateInputs =
                List(OrganizationUserUpdateInput(organizationUserRowArchived.userID, OrganizationUserRole.Admin)),
              organizationUserArchiveInputs = List(OrganizationUserArchiveInput(organizationUserRowArchived.userID)),
            )

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowArchived,
          )
        } yield ()
      }

      "fail with a ConflictError when another organization already has the slug, leaving the organization unchanged" in withContext {
        context =>
          import context.*

          for {
            instantNow              = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationSlug1       = OrganizationSlug.assume("slug-1")
            organizationSlug2       = OrganizationSlug.assume("slug-2")
            organizationDetailsRow1 = arbitrarySample[OrganizationDetailsRow]
              .copy(
                slug = organizationSlug1
              )
            organizationDetailsRow2 = arbitrarySample[OrganizationDetailsRow]
              .copy(
                slug = organizationSlug2
              )

            _ <- postgresClient
              .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow1))

            _ <- postgresClient
              .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow2))

            slugUpdate = Some(organizationDetailsRow2.slug)

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            updateOrganizationResult <- organizationManagementRepository
              .updateOrganization(
                organizationID = organizationDetailsRow1.organizationID,
                organizationStageOptUpdate = Some(organizationDetailsRow1.organizationStage),
                slugOptUpdate = slugUpdate,
                organizationUserUpdateInputs = Nil,
                organizationUserArchiveInputs = Nil,
              )
              .either
            serviceError = updateOrganizationResult.left.value

            _ = serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]
            _ = serviceError.message shouldBe "An organization with the given slug already exists"
            _ = serviceError.underlying.value shouldBe a[DbException]

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)

            _ = organizationDetailsRowsAll should have size 2
            _ = organizationDetailsRowsAll should contain theSameElementsAs List(
              organizationDetailsRow1,
              organizationDetailsRow2,
            )
          } yield ()
      }

      "leave an archived organization's details unchanged" in withContext { context =>
        import context.*

        for {
          instantNow                     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRowArchived = arbitrarySample[OrganizationDetailsRow].copy(isArchived = true)
          organizationNameUpdate         = arbitrarySample[OrganizationName]

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowArchived))

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationDetailsRowArchived.organizationID,
              nameOptUpdate = Some(organizationNameUpdate),
              organizationUserUpdateInputs = Nil,
              organizationUserArchiveInputs = Nil,
            )

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRowArchived)
        } yield ()
      }

      "leave the organization table unchanged when the organization does not exist" in withContext { context =>
        import context.*

        for {
          instantNow                = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow    = arbitrarySample[OrganizationDetailsRow]
          organizationIDNonExisting = arbitrarySample[OrganizationID]
          organizationNameUpdate    = arbitrarySample[OrganizationName]

          _ = organizationIDNonExisting shouldNot equal(organizationDetailsRow.organizationID)

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganization(
              organizationID = organizationIDNonExisting,
              nameOptUpdate = Some(organizationNameUpdate),
              organizationUserUpdateInputs = Nil,
              organizationUserArchiveInputs = Nil,
            )

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)
        } yield ()
      }

      "fail with a ConflictError when another organization already has the slug, storing no role change or removal" in withContext {
        context =>
          import context.*

          for {
            instantNow             = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"))
            organizationDetailsRowOther =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-2"))
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowUserPromoted = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.User,
            )
            organizationUserRowUserRemoved = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.User,
            )

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowOther)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUserPromoted)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUserRemoved)
                } yield ()
              )

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            updateOrganizationResult <- organizationManagementRepository
              .updateOrganization(
                organizationID = organizationDetailsRow.organizationID,
                slugOptUpdate = Some(organizationDetailsRowOther.slug),
                organizationUserUpdateInputs =
                  List(OrganizationUserUpdateInput(organizationUserRowUserPromoted.userID, OrganizationUserRole.Admin)),
                organizationUserArchiveInputs =
                  List(OrganizationUserArchiveInput(organizationUserRowUserRemoved.userID)),
              )
              .either
            serviceError = updateOrganizationResult.left.value

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = serviceError shouldBe a[ServiceError.ConflictError.UniqueConstraintViolation]

            _ = organizationDetailsRowsAll should contain theSameElementsAs List(
              organizationDetailsRow,
              organizationDetailsRowOther,
            )

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowUserPromoted,
              organizationUserRowUserRemoved,
            )
          } yield ()
      }

      "keep exactly one owner and never fail the update when a handover races an update removing the new owner" in withContext {
        context =>
          import context.*

          for {
            instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            iterations = 50

            organizationDetailsRowsWithOrganizationUserRows = List.tabulate(iterations) { index =>
              val organizationDetailsRow =
                arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume(s"slug-$index"))
              (
                organizationDetailsRow = organizationDetailsRow,
                organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
                  organizationID = organizationDetailsRow.organizationID,
                  userRole = OrganizationUserRole.Owner,
                ),
                organizationUserRowOwnerNew = arbitrarySample[OrganizationUserRow].copy(
                  organizationID = organizationDetailsRow.organizationID,
                  userRole = OrganizationUserRole.Admin,
                ),
              )
            }

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                    organizationDetailsRowWithOrganizationUserRows =>
                      organizationManagementQueries.insertOrganizationDetailsRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow
                      )
                  )
                  _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                    organizationDetailsRowWithOrganizationUserRows =>
                      for {
                        _ <- organizationManagementQueries.insertOrganizationUserRow(
                          organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner
                        )
                        _ <- organizationManagementQueries.insertOrganizationUserRow(
                          organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew
                        )
                      } yield ()
                  )
                } yield ()
              )

            _ = (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).repeat(iterations * 2)

            organizationDetailsRowsWithOrganizationUserRowsAndResults <- ZIO
              .foreach(organizationDetailsRowsWithOrganizationUserRows) {
                organizationDetailsRowWithOrganizationUserRows =>
                  val organizationID =
                    organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID

                  organizationManagementRepository
                    .updateOrganizationOwner(
                      organizationID,
                      organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner.userID,
                      organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew.userID,
                    )
                    .either
                    .zipPar(
                      organizationManagementRepository
                        .updateOrganization(
                          organizationID = organizationID,
                          organizationUserUpdateInputs = Nil,
                          organizationUserArchiveInputs = List(
                            OrganizationUserArchiveInput(
                              organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew.userID
                            )
                          ),
                        )
                        .either
                    )
                    .map((updateOrganizationOwnerResult, updateOrganizationResult) =>
                      (
                        organizationDetailsRowWithOrganizationUserRows = organizationDetailsRowWithOrganizationUserRows,
                        updateOrganizationOwnerResult = updateOrganizationOwnerResult,
                        updateOrganizationResult = updateOrganizationResult,
                      )
                    )
              }

            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = organizationDetailsRowsWithOrganizationUserRowsAndResults.foreach {
              organizationDetailsRowWithOrganizationUserRowsAndResults =>
                val organizationID =
                  organizationDetailsRowWithOrganizationUserRowsAndResults.organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID
                val results = List(
                  organizationDetailsRowWithOrganizationUserRowsAndResults.updateOrganizationOwnerResult,
                  organizationDetailsRowWithOrganizationUserRowsAndResults.updateOrganizationResult,
                )

                organizationDetailsRowWithOrganizationUserRowsAndResults.updateOrganizationResult shouldBe Right(())
                results.collect { case Left(serviceError) => serviceError }.foreach(
                  _ shouldBe a[ServiceError.ForbiddenError.InvalidAction]
                )

                organizationUserRowsAll.filter(organizationUserRow =>
                  organizationUserRow.organizationID == organizationID &&
                    organizationUserRow.userRole == OrganizationUserRole.Owner &&
                    !organizationUserRow.isArchived
                ) should have size 1
            }
          } yield ()
      }

      "never deadlock when an update changing several roles races a handover" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          iterations = 50

          organizationDetailsRowsWithOrganizationUserRows = List.tabulate(iterations) { index =>
            val organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume(s"slug-$index"))
            (
              organizationDetailsRow = organizationDetailsRow,
              organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.Owner,
              ),
              organizationUserRowOwnerNew = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.User,
              ),
              organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.User,
              ),
            )
          }

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                  organizationDetailsRowWithOrganizationUserRows =>
                    organizationManagementQueries.insertOrganizationDetailsRow(
                      organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow
                    )
                )
                _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                  organizationDetailsRowWithOrganizationUserRows =>
                    for {
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner
                      )
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew
                      )
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowUser
                      )
                    } yield ()
                )
              } yield ()
            )

          _ = (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).repeat(iterations * 2)

          organizationDetailsRowsWithOrganizationUserRowsAndResults <- ZIO
            .foreach(organizationDetailsRowsWithOrganizationUserRows) {
              organizationDetailsRowWithOrganizationUserRows =>
                val organizationID =
                  organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID

                organizationManagementRepository
                  .updateOrganizationOwner(
                    organizationID,
                    organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner.userID,
                    organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew.userID,
                  )
                  .either
                  .zipPar(
                    organizationManagementRepository
                      .updateOrganization(
                        organizationID = organizationID,
                        organizationUserUpdateInputs = List(
                          OrganizationUserUpdateInput(
                            organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew.userID,
                            OrganizationUserRole.Admin,
                          ),
                          OrganizationUserUpdateInput(
                            organizationDetailsRowWithOrganizationUserRows.organizationUserRowUser.userID,
                            OrganizationUserRole.Admin,
                          ),
                        ),
                        organizationUserArchiveInputs = Nil,
                      )
                      .either
                  )
                  .map((updateOrganizationOwnerResult, updateOrganizationResult) =>
                    (
                      organizationDetailsRowWithOrganizationUserRows = organizationDetailsRowWithOrganizationUserRows,
                      updateOrganizationOwnerResult = updateOrganizationOwnerResult,
                      updateOrganizationResult = updateOrganizationResult,
                    )
                  )
            }

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationDetailsRowsWithOrganizationUserRowsAndResults.foreach {
            organizationDetailsRowWithOrganizationUserRowsAndResults =>
              val organizationDetailsRowWithOrganizationUserRows =
                organizationDetailsRowWithOrganizationUserRowsAndResults.organizationDetailsRowWithOrganizationUserRows
              val organizationID = organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID

              organizationDetailsRowWithOrganizationUserRowsAndResults.updateOrganizationOwnerResult shouldBe Right(())
              organizationDetailsRowWithOrganizationUserRowsAndResults.updateOrganizationResult shouldBe Right(())

              organizationUserRowsAll
                .filter(organizationUserRow =>
                  organizationUserRow.organizationID == organizationID &&
                    organizationUserRow.userRole == OrganizationUserRole.Owner &&
                    !organizationUserRow.isArchived
                )
                .map(_.userID) shouldBe List(
                organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew.userID
              )
          }
        } yield ()
      }
    }

    "isUniqueOrganizationSlug" should {
      "return true when no organization uses the slug" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"))

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

          isSlugUnique <- organizationManagementRepository
            .isUniqueOrganizationSlug(OrganizationSlug.assume("slug-2"), None)

          _ = isSlugUnique shouldBe true
        } yield ()
      }

      "return false when an organization uses the slug" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

          isSlugUnique <- organizationManagementRepository
            .isUniqueOrganizationSlug(organizationDetailsRow.slug, None)

          _ = isSlugUnique shouldBe false
        } yield ()
      }

      "return true for the organization's own current slug when that organization is excluded" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]

            _ <- postgresClient
              .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))

            isSlugUnique <- organizationManagementRepository
              .isUniqueOrganizationSlug(organizationDetailsRow.slug, Some(organizationDetailsRow.organizationID))

            _ = isSlugUnique shouldBe true
          } yield ()
      }

      "return false for another organization's slug when an organization is excluded" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"))
          organizationDetailsRowOther =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-2"))

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow))
          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowOther))

          isSlugUnique <- organizationManagementRepository
            .isUniqueOrganizationSlug(organizationDetailsRowOther.slug, Some(organizationDetailsRow.organizationID))

          _ = isSlugUnique shouldBe false
        } yield ()
      }

      "return false when an archived organization uses the slug" in withContext { context =>
        import context.*

        for {
          organizationDetailsRowArchived = arbitrarySample[OrganizationDetailsRow].copy(isArchived = true)

          _ <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowArchived))

          isSlugUnique <- organizationManagementRepository
            .isUniqueOrganizationSlug(organizationDetailsRowArchived.slug, None)

          _ = isSlugUnique shouldBe false
        } yield ()
      }
    }

    "getOrganizationUsers" should {
      "return the current memberships of the requested users in user ID order" in withContext { context =>
        import context.*

        for {
          organizationID           = arbitrarySample[OrganizationID]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationID,
            userRole = OrganizationUserRole.User,
          )
          organizationUserRowOther = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationID,
            userRole = OrganizationUserRole.Admin,
          )
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationID)

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOther)
              } yield ()
            )

          organizationUserRows <- organizationManagementRepository
            .getOrganizationUsers(
              organizationID,
              NonEmptyChunk(organizationUserRowUser.userID, organizationUserRowOwner.userID),
            )

          _ = organizationUserRows shouldBe List(organizationUserRowOwner, organizationUserRowUser).sortBy(
            _.userID.value.toString
          )
        } yield ()
      }

      "return no membership for requested users who do not belong to the organization" in withContext { context =>
        import context.*

        for {
          organizationUserRow        = arbitrarySample[OrganizationUserRow]
          organizationUserRowForeign = arbitrarySample[OrganizationUserRow].copy(userID = organizationUserRow.userID)
          userIDUnknown              = arbitrarySample[UserID]
          organizationDetailsRow     =
            arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRow.organizationID)
          organizationDetailsRowForeign =
            arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRowForeign.organizationID)

          _ = organizationUserRowForeign.organizationID shouldNot equal(organizationUserRow.organizationID)
          _ = userIDUnknown shouldNot equal(organizationUserRow.userID)
          _ = organizationDetailsRowForeign.slug shouldNot equal(organizationDetailsRow.slug)

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowForeign)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowForeign)
              } yield ()
            )

          organizationUserRows <- organizationManagementRepository
            .getOrganizationUsers(
              organizationUserRow.organizationID,
              NonEmptyChunk(organizationUserRow.userID, userIDUnknown),
            )

          _ = organizationUserRows shouldBe List(organizationUserRow)
        } yield ()
      }

      "return no membership for a requested user whose membership is archived" in withContext { context =>
        import context.*

        for {
          organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(isArchived = true)
          organizationDetailsRow      =
            arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRowArchived.organizationID)

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
              } yield ()
            )

          organizationUserRows <- organizationManagementRepository
            .getOrganizationUsers(
              organizationUserRowArchived.organizationID,
              NonEmptyChunk.single(organizationUserRowArchived.userID),
            )

          _ = organizationUserRows shouldBe Nil
        } yield ()
      }
    }

    "getUserOrganizations" should {
      "return the user's organizations with the most recent membership first and without other users' memberships" in withContext {
        context =>
          import context.*

          for {
            instantNow  = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            userID      = arbitrarySample[UserID]
            userIDOther = arbitrarySample[UserID]

            _ = userID shouldNot equal(userIDOther)

            organizationLogoImageAsset2 = arbitrarySample[OrganizationLogoImageAsset]
            organizationLogoImageAsset3 = arbitrarySample[OrganizationLogoImageAsset]

            organizationDetailsRow1 = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None, createdAt = CreatedAt(instantNow), updatedAt = UpdatedAt(instantNow))
            organizationDetailsRow2 = arbitrarySample[OrganizationDetailsRow]
              .copy(
                logoImageAsset = Some(organizationLogoImageAsset2),
                createdAt = CreatedAt(instantNow),
                updatedAt = UpdatedAt(instantNow),
              )
            organizationDetailsRow3 = arbitrarySample[OrganizationDetailsRow]
              .copy(
                logoImageAsset = Some(organizationLogoImageAsset3),
                createdAt = CreatedAt(instantNow),
                updatedAt = UpdatedAt(instantNow),
              )

            _ = List(
              organizationDetailsRow1.organizationID,
              organizationDetailsRow2.organizationID,
              organizationDetailsRow3.organizationID,
            ).distinct should have size 3
            _ = List(
              organizationDetailsRow1.slug,
              organizationDetailsRow2.slug,
              organizationDetailsRow3.slug,
            ).distinct should have size 3

            organizationUserRow1 = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationDetailsRow1.organizationID,
                userID = userID,
                createdAt = CreatedAt(instantNow),
                updatedAt = UpdatedAt(instantNow),
              )
            organizationUserRow2 = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationDetailsRow2.organizationID,
                userID = userID,
                createdAt = CreatedAt(instantNow.plusSeconds(10)),
                updatedAt = UpdatedAt(instantNow.plusSeconds(10)),
              )
            organizationUserRow3 = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationDetailsRow3.organizationID,
                userID = userID,
                createdAt = CreatedAt(instantNow.plusSeconds(20)),
                updatedAt = UpdatedAt(instantNow.plusSeconds(20)),
              )
            organizationUserRoleOther <-
              Random.shuffle(OrganizationUserRole.values.toList.filterNot(_ == OrganizationUserRole.Owner)).map(_.head)
            organizationUserRowOther = arbitrarySample[OrganizationUserRow]
              .copy(
                organizationID = organizationDetailsRow2.organizationID,
                userID = userIDOther,
                userRole = organizationUserRoleOther,
                createdAt = CreatedAt(instantNow.plusSeconds(30)),
                updatedAt = UpdatedAt(instantNow.plusSeconds(30)),
              )

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow1)
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow2)
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow3)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow1)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow2)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow3)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOther)
                } yield ()
              )

            organizationAndUserDetailsRows <- organizationManagementRepository
              .getUserOrganizations(userID)

            _ = organizationAndUserDetailsRows shouldBe List(
              OrganizationAndUserDetailsRow(
                organizationID = organizationDetailsRow3.organizationID,
                name = organizationDetailsRow3.name,
                slug = organizationDetailsRow3.slug,
                userRole = organizationUserRow3.userRole,
                logoImageNormalizedS3BucketKey = Some(organizationLogoImageAsset3.value.imageNormalizedS3BucketKey),
              ),
              OrganizationAndUserDetailsRow(
                organizationID = organizationDetailsRow2.organizationID,
                name = organizationDetailsRow2.name,
                slug = organizationDetailsRow2.slug,
                userRole = organizationUserRow2.userRole,
                logoImageNormalizedS3BucketKey = Some(organizationLogoImageAsset2.value.imageNormalizedS3BucketKey),
              ),
              OrganizationAndUserDetailsRow(
                organizationID = organizationDetailsRow1.organizationID,
                name = organizationDetailsRow1.name,
                slug = organizationDetailsRow1.slug,
                userRole = organizationUserRow1.userRole,
                logoImageNormalizedS3BucketKey = None,
              ),
            )
          } yield ()
      }

      "return memberships that share a creation time in organization ID order" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          userID     = arbitrarySample[UserID]

          organizationDetailsRow1 = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None, createdAt = CreatedAt(instantNow), updatedAt = UpdatedAt(instantNow))
          organizationDetailsRow2 = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None, createdAt = CreatedAt(instantNow), updatedAt = UpdatedAt(instantNow))

          _ = organizationDetailsRow1.organizationID shouldNot equal(organizationDetailsRow2.organizationID)
          _ = organizationDetailsRow1.slug shouldNot equal(organizationDetailsRow2.slug)

          organizationUserRow1 = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationDetailsRow1.organizationID,
              userID = userID,
              createdAt = CreatedAt(instantNow),
              updatedAt = UpdatedAt(instantNow),
            )
          organizationUserRow2 = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationDetailsRow2.organizationID,
              userID = userID,
              createdAt = CreatedAt(instantNow),
              updatedAt = UpdatedAt(instantNow),
            )

          // Postgres compares uuid bytewise, which matches the lowercase hex string order but not java.util.UUID.compareTo.
          organizationUserRowsExpectedOrder =
            List(organizationUserRow1, organizationUserRow2).sortBy(_.organizationID.value.toString)

          organizationAndUserDetailsRowsExpected = List(
            OrganizationAndUserDetailsRow(
              organizationID = organizationDetailsRow1.organizationID,
              name = organizationDetailsRow1.name,
              slug = organizationDetailsRow1.slug,
              userRole = organizationUserRow1.userRole,
              logoImageNormalizedS3BucketKey = None,
            ),
            OrganizationAndUserDetailsRow(
              organizationID = organizationDetailsRow2.organizationID,
              name = organizationDetailsRow2.name,
              slug = organizationDetailsRow2.slug,
              userRole = organizationUserRow2.userRole,
              logoImageNormalizedS3BucketKey = None,
            ),
          ).sortBy(_.organizationID.value.toString)

          // Inserted in reverse of the expected order so insertion order cannot satisfy the assertion.
          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow1)
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow2)
                _ <- ZIO.foreachDiscard(organizationUserRowsExpectedOrder.reverse)(
                  organizationManagementQueries.insertOrganizationUserRow
                )
              } yield ()
            )

          organizationAndUserDetailsRows <- organizationManagementRepository
            .getUserOrganizations(userID)

          _ = organizationAndUserDetailsRows shouldBe organizationAndUserDetailsRowsExpected
        } yield ()
      }

      "return an empty list when the user has no memberships" in withContext { context =>
        import context.*

        for {
          userID = arbitrarySample[UserID]

          organizationAndUserDetailsRows <- organizationManagementRepository
            .getUserOrganizations(userID)

          _ = organizationAndUserDetailsRows shouldBe Nil
        } yield ()
      }

      "return no organization the user has been removed from" in withContext { context =>
        import context.*

        for {
          userID                  = arbitrarySample[UserID]
          organizationDetailsRow1 =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"))
          organizationDetailsRow2 =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-2"))
          organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow1.organizationID,
            userID = userID,
          )
          organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow2.organizationID,
            userID = userID,
            isArchived = true,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow1)
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow2)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
              } yield ()
            )

          organizationAndUserDetailsRows <- organizationManagementRepository
            .getUserOrganizations(userID)

          _ = organizationAndUserDetailsRows shouldBe List(
            OrganizationAndUserDetailsRow(
              organizationID = organizationDetailsRow1.organizationID,
              name = organizationDetailsRow1.name,
              slug = organizationDetailsRow1.slug,
              userRole = organizationUserRow.userRole,
              logoImageNormalizedS3BucketKey =
                organizationDetailsRow1.logoImageAsset.map(_.value.imageNormalizedS3BucketKey),
            )
          )
        } yield ()
      }

      "return no organization that has been archived" in withContext { context =>
        import context.*

        for {
          userID                 = arbitrarySample[UserID]
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-1"), isArchived = false)
          organizationDetailsRowArchived =
            arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume("slug-2"), isArchived = true)
          organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userID,
          )
          organizationUserRowOrganizationArchived = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRowArchived.organizationID,
            userID = userID,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowArchived)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOrganizationArchived)
              } yield ()
            )

          organizationAndUserDetailsRows <- organizationManagementRepository
            .getUserOrganizations(userID)

          _ = organizationAndUserDetailsRows shouldBe List(
            OrganizationAndUserDetailsRow(
              organizationID = organizationDetailsRow.organizationID,
              name = organizationDetailsRow.name,
              slug = organizationDetailsRow.slug,
              userRole = organizationUserRow.userRole,
              logoImageNormalizedS3BucketKey =
                organizationDetailsRow.logoImageAsset.map(_.value.imageNormalizedS3BucketKey),
            )
          )
        } yield ()
      }
    }

    "updateOrganizationOwner" should {
      "make the new owner the owner and the previous owner an admin" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRoleOwnerNew <-
            Random.shuffle(OrganizationUserRole.values.toList.filterNot(_ == OrganizationUserRole.Owner)).map(_.head)
          organizationUserRowOwnerNew = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = organizationUserRoleOwnerNew,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwnerNew)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .updateOrganizationOwner(
              organizationDetailsRow.organizationID,
              organizationUserRowOwner.userID,
              organizationUserRowOwnerNew.userID,
            )

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner.copy(userRole = OrganizationUserRole.Admin, updatedAt = UpdatedAt(instantNow)),
            organizationUserRowOwnerNew.copy(userRole = OrganizationUserRole.Owner, updatedAt = UpdatedAt(instantNow)),
            organizationUserRowUser,
          )
        } yield ()
      }

      "fail with a ForbiddenError when the new owner is not a current user of the organization, changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Admin,
              isArchived = true,
            )

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
                } yield ()
              )

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            updateOrganizationOwnerResult <- organizationManagementRepository
              .updateOrganizationOwner(
                organizationDetailsRow.organizationID,
                organizationUserRowOwner.userID,
                organizationUserRowArchived.userID,
              )
              .either
            serviceError = updateOrganizationOwnerResult.left.value

            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "updateOrganizationOwner",
              s"User [${organizationUserRowArchived.userID}] is not a current user of organization [${organizationDetailsRow.organizationID}]",
            )

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowArchived,
            )
          } yield ()
      }

      "fail with a ForbiddenError when the new owner is already the owner, changing nothing" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          updateOrganizationOwnerResult <- organizationManagementRepository
            .updateOrganizationOwner(
              organizationDetailsRow.organizationID,
              organizationUserRowOwner.userID,
              organizationUserRowOwner.userID,
            )
            .either
          serviceError = updateOrganizationOwnerResult.left.value

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganizationOwner",
            s"User [${organizationUserRowOwner.userID}] is already the owner of organization [${organizationDetailsRow.organizationID}]",
          )

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowUser,
          )
        } yield ()
      }

      "fail with a ForbiddenError when the user is not the owner, changing nothing" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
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

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowAdmin)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          updateOrganizationOwnerResult <- organizationManagementRepository
            .updateOrganizationOwner(
              organizationDetailsRow.organizationID,
              organizationUserRowAdmin.userID,
              organizationUserRowUser.userID,
            )
            .either
          serviceError = updateOrganizationOwnerResult.left.value

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "updateOrganizationOwner",
            s"User [${organizationUserRowAdmin.userID}] is not the owner of organization [${organizationDetailsRow.organizationID}]",
          )

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowAdmin,
            organizationUserRowUser,
          )
        } yield ()
      }

      "keep exactly one owner when two handovers run in parallel" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          iterations = 50

          organizationDetailsRowsWithOrganizationUserRows = List.tabulate(iterations) { index =>
            val organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume(s"slug-$index"))
            (
              organizationDetailsRow = organizationDetailsRow,
              organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.Owner,
              ),
              organizationUserRowOwnerNew1 = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.Admin,
              ),
              organizationUserRowOwnerNew2 = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.User,
              ),
            )
          }

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                  organizationDetailsRowWithOrganizationUserRows =>
                    organizationManagementQueries.insertOrganizationDetailsRow(
                      organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow
                    )
                )
                _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                  organizationDetailsRowWithOrganizationUserRows =>
                    for {
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner
                      )
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew1
                      )
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew2
                      )
                    } yield ()
                )
              } yield ()
            )

          _ = (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).repeat(iterations * 2)

          organizationDetailsRowsWithOrganizationUserRowsAndResults <- ZIO
            .foreach(organizationDetailsRowsWithOrganizationUserRows) {
              organizationDetailsRowWithOrganizationUserRows =>
                val organizationID =
                  organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID
                val userIDOwner = organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner.userID

                ZIO
                  .collectAllPar(
                    List(
                      organizationManagementRepository
                        .updateOrganizationOwner(
                          organizationID,
                          userIDOwner,
                          organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew1.userID,
                        )
                        .either,
                      organizationManagementRepository
                        .updateOrganizationOwner(
                          organizationID,
                          userIDOwner,
                          organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew2.userID,
                        )
                        .either,
                    )
                  )
                  .map(updateOrganizationOwnerResults =>
                    (
                      organizationDetailsRowWithOrganizationUserRows = organizationDetailsRowWithOrganizationUserRows,
                      updateOrganizationOwnerResults = updateOrganizationOwnerResults,
                    )
                  )
            }

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationDetailsRowsWithOrganizationUserRowsAndResults.foreach {
            organizationDetailsRowWithOrganizationUserRowsAndResults =>
              val organizationID =
                organizationDetailsRowWithOrganizationUserRowsAndResults.organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID
              val updateOrganizationOwnerResults =
                organizationDetailsRowWithOrganizationUserRowsAndResults.updateOrganizationOwnerResults

              updateOrganizationOwnerResults.count(_.isRight) shouldBe 1
              updateOrganizationOwnerResults.collect { case Left(serviceError) => serviceError }.foreach(
                _ shouldBe a[ServiceError.ForbiddenError.InvalidAction]
              )
              updateOrganizationOwnerResults.count(_.isLeft) shouldBe 1

              organizationUserRowsAll.filter(organizationUserRow =>
                organizationUserRow.organizationID == organizationID &&
                  organizationUserRow.userRole == OrganizationUserRole.Owner &&
                  !organizationUserRow.isArchived
              ) should have size 1
          }
        } yield ()
      }
    }

    "archiveOrganizationUser" should {
      "archive only the leaving user's own membership" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationID           = arbitrarySample[OrganizationID]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowLeaving = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationID,
            userRole = OrganizationUserRole.User,
          )
          organizationUserRowOther = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationID,
            userRole = OrganizationUserRole.Admin,
          )
          organizationUserRowElsewhere = arbitrarySample[OrganizationUserRow].copy(
            userID = organizationUserRowLeaving.userID,
            userRole = OrganizationUserRole.User,
          )

          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationID)
          organizationDetailsRowElsewhere =
            arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRowElsewhere.organizationID)

          _ = organizationUserRowElsewhere.organizationID shouldNot equal(organizationID)
          _ = organizationDetailsRowElsewhere.slug shouldNot equal(organizationDetailsRow.slug)

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowElsewhere)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowLeaving)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOther)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowElsewhere)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .archiveOrganizationUser(organizationID, organizationUserRowLeaving.userID)

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowLeaving.copy(isArchived = true, updatedAt = UpdatedAt(instantNow)),
            organizationUserRowOther,
            organizationUserRowElsewhere,
          )
        } yield ()
      }

      "fail with an UnexpectedError when the leaving user is not a current user of the organization, changing nothing" in withContext {
        context =>
          import context.*

          for {
            instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationID           = arbitrarySample[OrganizationID]
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationID,
              userRole = OrganizationUserRole.User,
              isArchived = true,
            )
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationID)

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
                } yield ()
              )

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            archiveOrganizationUserResult <- organizationManagementRepository
              .archiveOrganizationUser(organizationID, organizationUserRowArchived.userID)
              .either
            serviceError = archiveOrganizationUserResult.left.value

            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = serviceError shouldBe ServiceError.InternalServerError.UnexpectedError(
              s"Organization user not found for organization ID: [$organizationID] and user ID: [${organizationUserRowArchived.userID}]"
            )

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowArchived,
            )
          } yield ()
      }
      "fail with a ForbiddenError when the leaving user is the owner, changing nothing" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          archiveOrganizationUserResult <- organizationManagementRepository
            .archiveOrganizationUser(organizationDetailsRow.organizationID, organizationUserRowOwner.userID)
            .either
          serviceError = archiveOrganizationUserResult.left.value

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
            "archiveOrganizationUser",
            s"User [${organizationUserRowOwner.userID}] is the owner of organization [${organizationDetailsRow.organizationID}] and cannot leave; hand over ownership first",
          )

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowUser,
          )
        } yield ()
      }
    }

    "archiveOrganization" should {
      "archive the organization and leave every membership unchanged" in withContext { context =>
        import context.*

        for {
          instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userRole = OrganizationUserRole.User,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowUser)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .archiveOrganization(organizationDetailsRow.organizationID, organizationUserRowOwner.userID)

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(
            organizationDetailsRow.copy(isArchived = true, updatedAt = UpdatedAt(instantNow))
          )
          _ = organizationDetailsRowsAll.head.updatedAt shouldNot equal(organizationDetailsRow.updatedAt)

          _ = organizationUserRowsAll should contain theSameElementsAs List(
            organizationUserRowOwner,
            organizationUserRowUser,
          )
        } yield ()
      }

      "leave an already archived organization unchanged" in withContext { context =>
        import context.*

        for {
          instantNow                     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          organizationDetailsRowArchived = arbitrarySample[OrganizationDetailsRow].copy(isArchived = true)
          organizationUserRowOwner       = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRowArchived.organizationID,
            userRole = OrganizationUserRole.Owner,
          )

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowArchived)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
              } yield ()
            )

          _ = inSequence(
            (() => timeProviderMock.instantNow)
              .expects()
              .returningZIO(instantNow)
              .once()
          )

          _ <- organizationManagementRepository
            .archiveOrganization(organizationDetailsRowArchived.organizationID, organizationUserRowOwner.userID)

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRowArchived)

          _ = organizationUserRowsAll shouldBe List(organizationUserRowOwner)
        } yield ()
      }
      "fail with a ForbiddenError when the user is an admin, leaving the organization unchanged" in withContext {
        context =>
          import context.*

          for {
            instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationUserRowAdmin = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Admin,
            )

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowAdmin)
                } yield ()
              )

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            archiveOrganizationResult <- organizationManagementRepository
              .archiveOrganization(organizationDetailsRow.organizationID, organizationUserRowAdmin.userID)
              .either
            serviceError = archiveOrganizationResult.left.value

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "archiveOrganization",
              s"User [${organizationUserRowAdmin.userID}] is not the owner of organization [${organizationDetailsRow.organizationID}]",
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwner,
              organizationUserRowAdmin,
            )
          } yield ()
      }

      "fail with a ForbiddenError when the user does not belong to the organization, leaving the organization unchanged" in withContext {
        context =>
          import context.*

          for {
            instantNow               = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow   = arbitrarySample[OrganizationDetailsRow]
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )
            userIDOutsideOrganization = arbitrarySample[UserID]

            _ = userIDOutsideOrganization shouldNot equal(organizationUserRowOwner.userID)

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                } yield ()
              )

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            archiveOrganizationResult <- organizationManagementRepository
              .archiveOrganization(organizationDetailsRow.organizationID, userIDOutsideOrganization)
              .either
            serviceError = archiveOrganizationResult.left.value

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "archiveOrganization",
              s"User [$userIDOutsideOrganization] is not the owner of organization [${organizationDetailsRow.organizationID}]",
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            _ = organizationUserRowsAll shouldBe List(organizationUserRowOwner)
          } yield ()
      }

      "fail with a ForbiddenError when the user handed ownership over before archiving, leaving the organization unchanged" in withContext {
        context =>
          import context.*

          for {
            instantNow                     = Instant.now.truncatedTo(ChronoUnit.MILLIS)
            organizationDetailsRow         = arbitrarySample[OrganizationDetailsRow]
            organizationUserRowOwnerFormer = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Admin,
            )
            organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userRole = OrganizationUserRole.Owner,
            )

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwnerFormer)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
                } yield ()
              )

            _ = inSequence(
              (() => timeProviderMock.instantNow)
                .expects()
                .returningZIO(instantNow)
                .once()
            )

            archiveOrganizationResult <- organizationManagementRepository
              .archiveOrganization(organizationDetailsRow.organizationID, organizationUserRowOwnerFormer.userID)
              .either
            serviceError = archiveOrganizationResult.left.value

            organizationDetailsRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = serviceError shouldBe ServiceError.ForbiddenError.InvalidAction(
              "archiveOrganization",
              s"User [${organizationUserRowOwnerFormer.userID}] is not the owner of organization [${organizationDetailsRow.organizationID}]",
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowOwnerFormer,
              organizationUserRowOwner,
            )
          } yield ()
      }

      "never deadlock or archive after a handover when archive and handover run in parallel" in withContext { context =>
        import context.*

        for {
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)
          iterations = 50

          organizationDetailsRowsWithOrganizationUserRows = List.tabulate(iterations) { index =>
            val organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(slug = OrganizationSlug.assume(s"slug-$index"))
            (
              organizationDetailsRow = organizationDetailsRow,
              organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.Owner,
              ),
              organizationUserRowOwnerNew = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.Admin,
              ),
              organizationUserRowUser = arbitrarySample[OrganizationUserRow].copy(
                organizationID = organizationDetailsRow.organizationID,
                userRole = OrganizationUserRole.User,
              ),
            )
          }

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                  organizationDetailsRowWithOrganizationUserRows =>
                    organizationManagementQueries.insertOrganizationDetailsRow(
                      organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow
                    )
                )
                _ <- ZIO.foreachDiscard(organizationDetailsRowsWithOrganizationUserRows)(
                  organizationDetailsRowWithOrganizationUserRows =>
                    for {
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner
                      )
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew
                      )
                      _ <- organizationManagementQueries.insertOrganizationUserRow(
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowUser
                      )
                    } yield ()
                )
              } yield ()
            )

          _ = (() => timeProviderMock.instantNow).expects().returningZIO(instantNow).repeat(iterations * 2)

          organizationDetailsRowsWithOrganizationUserRowsAndResults <- ZIO
            .foreach(organizationDetailsRowsWithOrganizationUserRows) {
              organizationDetailsRowWithOrganizationUserRows =>
                val organizationID =
                  organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID

                organizationManagementRepository
                  .archiveOrganization(
                    organizationID,
                    organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner.userID,
                  )
                  .either
                  .zipPar(
                    organizationManagementRepository
                      .updateOrganizationOwner(
                        organizationID,
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwner.userID,
                        organizationDetailsRowWithOrganizationUserRows.organizationUserRowOwnerNew.userID,
                      )
                      .either
                  )
                  .map((archiveOrganizationResult, updateOrganizationOwnerResult) =>
                    (
                      organizationDetailsRowWithOrganizationUserRows = organizationDetailsRowWithOrganizationUserRows,
                      archiveOrganizationResult = archiveOrganizationResult,
                      updateOrganizationOwnerResult = updateOrganizationOwnerResult,
                    )
                  )
            }

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = organizationDetailsRowsWithOrganizationUserRowsAndResults.foreach {
            organizationDetailsRowWithOrganizationUserRowsAndResults =>
              val organizationID =
                organizationDetailsRowWithOrganizationUserRowsAndResults.organizationDetailsRowWithOrganizationUserRows.organizationDetailsRow.organizationID

              List(
                organizationDetailsRowWithOrganizationUserRowsAndResults.archiveOrganizationResult,
                organizationDetailsRowWithOrganizationUserRowsAndResults.updateOrganizationOwnerResult,
              ).foreach {
                case Right(())          => succeed
                case Left(serviceError) => serviceError shouldBe a[ServiceError.ForbiddenError.InvalidAction]
              }

              organizationUserRowsAll.filter(organizationUserRow =>
                organizationUserRow.organizationID == organizationID &&
                  organizationUserRow.userRole == OrganizationUserRole.Owner &&
                  !organizationUserRow.isArchived
              ) should have size 1

              organizationDetailsRowsAll
                .filter(_.organizationID == organizationID)
                .map(_.isArchived) shouldBe List(
                organizationDetailsRowWithOrganizationUserRowsAndResults.archiveOrganizationResult.isRight
              )
          }
        } yield ()
      }
    }

    "schema" should {
      "declare the named slug constraint and the current-membership and single-owner partial unique indexes" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsUniqueConstraintNames <- postgresClient
              .executeQuery(
                sql"""SELECT con.conname
                   |FROM pg_catalog.pg_constraint con
                   |JOIN pg_catalog.pg_class rel ON rel.oid = con.conrelid
                   |JOIN pg_catalog.pg_namespace nsp ON nsp.oid = rel.relnamespace
                   |WHERE nsp.nspname = ${repositoryConfig.schema}
                   |AND rel.relname = ${repositoryConfig.organizationDetailsTable}
                   |AND con.contype = 'u'""".stripMargin.query[String].to[List]
              )
            organizationUserUniqueIndexes <- postgresClient
              .executeQuery(
                sql"""SELECT idx.relname, ind.indisunique, pg_catalog.pg_get_expr(ind.indpred, ind.indrelid)
                   |FROM pg_catalog.pg_index ind
                   |JOIN pg_catalog.pg_class idx ON idx.oid = ind.indexrelid
                   |JOIN pg_catalog.pg_class rel ON rel.oid = ind.indrelid
                   |JOIN pg_catalog.pg_namespace nsp ON nsp.oid = rel.relnamespace
                   |WHERE nsp.nspname = ${repositoryConfig.schema}
                   |AND rel.relname = ${repositoryConfig.organizationUserTable}
                   |AND ind.indpred IS NOT NULL""".stripMargin.query[(String, Boolean, String)].to[List]
              )

            _ = organizationDetailsUniqueConstraintNames shouldBe List("uq_organization_details_slug")

            _ = organizationUserUniqueIndexes should contain theSameElementsAs List(
              ("uq_organization_user_active_user", true, "(is_archived = false)"),
              ("uq_organization_user_owner", true, "((user_role = 'Owner'::text) AND (is_archived = false))"),
            )
          } yield ()
      }

      "declare the organization archive flag as required with no default" in withContext { context =>
        import context.*

        for {
          organizationDetailsIsArchivedColumns <- postgresClient
            .executeQuery(
              sql"""SELECT data_type, is_nullable, column_default
                   |FROM information_schema.columns
                   |WHERE table_schema = ${repositoryConfig.schema}
                   |AND table_name = ${repositoryConfig.organizationDetailsTable}
                   |AND column_name = 'is_archived'""".stripMargin.query[(String, String, Option[String])].to[List]
            )

          _ = organizationDetailsIsArchivedColumns shouldBe List(("boolean", "NO", None))
        } yield ()
      }

      "declare the foreign key from organization users to organization details with on delete restrict" in withContext {
        context =>
          import context.*

          for {
            organizationUserForeignKeys <- postgresClient
              .executeQuery(
                sql"""SELECT con.conname, ref.relname, con.confdeltype
                   |FROM pg_catalog.pg_constraint con
                   |JOIN pg_catalog.pg_class rel ON rel.oid = con.conrelid
                   |JOIN pg_catalog.pg_class ref ON ref.oid = con.confrelid
                   |JOIN pg_catalog.pg_namespace nsp ON nsp.oid = rel.relnamespace
                   |WHERE nsp.nspname = ${repositoryConfig.schema}
                   |AND rel.relname = ${repositoryConfig.organizationUserTable}
                   |AND con.contype = 'f'""".stripMargin.query[(String, String, String)].to[List]
              )

            _ = organizationUserForeignKeys shouldBe List(
              ("fk_organization_user_organization_details", repositoryConfig.organizationDetailsTable, "r")
            )
          } yield ()
      }

      "reject a membership whose organization does not exist" in withContext { context =>
        import context.*

        for {
          organizationUserRow = arbitrarySample[OrganizationUserRow]

          insertOrganizationUserRowResult <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationUserRow(organizationUserRow))
            .either
          dbException = insertOrganizationUserRowResult.left.value

          organizationDetailsRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = dbException.getCause match {
            case psqlException: PSQLException =>
              psqlException.getSQLState shouldBe PSQLState.FOREIGN_KEY_VIOLATION.getState
              psqlException.getServerErrorMessage.getConstraint shouldBe "fk_organization_user_organization_details"
            case throwable => fail(s"Expected a PSQLException, got: [$throwable]")
          }

          _ = organizationDetailsRowsAll shouldBe empty
          _ = organizationUserRowsAll shouldBe empty
        } yield ()
      }

      "reject a second current membership of the same person in one organization" in withContext { context =>
        import context.*

        for {
          organizationUserRow       = arbitrarySample[OrganizationUserRow].copy(userRole = OrganizationUserRole.User)
          organizationUserRowSecond = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationUserRow.organizationID,
            userID = organizationUserRow.userID,
            userRole = OrganizationUserRole.User,
          )
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
              } yield ()
            )

          insertOrganizationUserRowResult <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationUserRow(organizationUserRowSecond))
            .either
          dbException = insertOrganizationUserRowResult.left.value

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = findUniqueConstraintViolated(dbException) shouldBe Some("uq_organization_user_active_user")

          _ = organizationUserRowsAll shouldBe List(organizationUserRow)
        } yield ()
      }

      "reject a second current owner in one organization" in withContext { context =>
        import context.*

        for {
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow].copy(userRole = OrganizationUserRole.Owner)
          organizationUserRowOwnerSecond = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationUserRowOwner.organizationID,
            userRole = OrganizationUserRole.Owner,
          )
          organizationDetailsRow =
            arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRowOwner.organizationID)

          _ <- postgresClient
            .executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwner)
              } yield ()
            )

          insertOrganizationUserRowResult <- postgresClient
            .executeQuery(organizationManagementQueries.insertOrganizationUserRow(organizationUserRowOwnerSecond))
            .either
          dbException = insertOrganizationUserRowResult.left.value

          organizationUserRowsAll <-
            postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

          _ = findUniqueConstraintViolated(dbException) shouldBe Some("uq_organization_user_owner")

          _ = organizationUserRowsAll shouldBe List(organizationUserRowOwner)
        } yield ()
      }

      "allow a person whose membership was archived to hold a new current membership, even as owner" in withContext {
        context =>
          import context.*

          for {
            organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
              userRole = OrganizationUserRole.Owner,
              isArchived = true,
            )
            organizationUserRowRejoined = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationUserRowArchived.organizationID,
              userID = organizationUserRowArchived.userID,
              userRole = OrganizationUserRole.Owner,
            )
            organizationDetailsRow =
              arbitrarySample[OrganizationDetailsRow].copy(organizationID = organizationUserRowArchived.organizationID)

            _ <- postgresClient
              .executeQuery(
                for {
                  _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
                  _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowRejoined)
                } yield ()
              )

            organizationUserRowsAll <-
              postgresClient.executeQuery(organizationManagementQueries.getAllOrganizationUserRowsTesting)

            _ = organizationUserRowsAll should contain theSameElementsAs List(
              organizationUserRowArchived,
              organizationUserRowRejoined,
            )
          } yield ()
      }
    }
  }

  private final case class Context(
      repositoryConfig: RepositoryConfig,
      postgresClient: PostgreSQLTestClient,
      organizationManagementQueries: OrganizationManagementQueries,
      timeProviderMock: TimeProvider,
      idGeneratorMock: IDGenerator,
      organizationManagementRepository: OrganizationManagementRepository,
  )

  private def withContext[A](f: Context => Task[A]): A =
    ZIO
      .serviceWithZIO[Context](f)
      .provide(
        ZLayer.fromFunction(Context.apply),
        ZLayer.succeed(
          RepositoryConfig(
            schema = "local_schema",
            organizationDetailsTable = "organization_details",
            organizationUserTable = "organization_user",
          )
        ),
        ZLayer.succeed(withContainers(PostgreSQLTestClientConfig.from(_))),
        PostgreSQLTestClient.liveScoped,
        ZLayer.service[PostgreSQLTestClient].flatMap(_.get.databaseLive),
        OrganizationManagementQueries.live,
        ZLayer.succeed(mock[TimeProvider]),
        ZLayer.succeed(mock[IDGenerator]),
        OrganizationManagementRepository.live,
      )
      .zioValue
}
