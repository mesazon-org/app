package io.mesazon.gateway.it

import com.dimafeng.testcontainers.DockerComposeContainer
import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient.given
import io.mesazon.gateway.it.harness.GatewayAcceptanceTest
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.transform.given
import io.mesazon.gateway.utils.*
import io.scalaland.chimney.dsl.*
import org.scalacheck.Gen
import org.scalatest.DoNotDiscover
import smithy4s.Nullable
import sttp.model.*
import zio.*

import java.time.Instant
import java.time.temporal.ChronoUnit

@DoNotDiscover
class CatalogueApiSpec(dockerComposeContainer: => DockerComposeContainer)
    extends GatewayAcceptanceTest(dockerComposeContainer),
      CatalogueSmithyArbitraries,
      RepositoryArbitraries {

  override def beforeEach(): Unit = {
    super.beforeEach()

    withContext { context =>
      import context.*

      postgresClient.truncateTable(
        repositoryConfig.schema,
        repositoryConfig.userDetailsTable,
        repositoryConfig.organizationDetailsTable,
        repositoryConfig.organizationUserTable,
        repositoryConfig.catalogueItemTable,
        repositoryConfig.catalogueItemVariantTable,
      )
    }
  }

  "Catalogue Service API" when {
    "POST /catalogue/item" should {
      "successfully insert a catalogue item with multiple variants" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemVariantSku1    = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("sku1"))))
          catalogueItemVariantSku2    = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("sku2"))))
          catalogueItemVariantInsert1 = arbitrarySample[CatalogueItemVariantInsert]
            .copy(sku = catalogueItemVariantSku1)
          catalogueItemVariantInsert2 = arbitrarySample[CatalogueItemVariantInsert]
            .copy(sku = catalogueItemVariantSku2)
          catalogueItemPostRequest = CatalogueItemPostRequest(
            name = arbitrarySample[CatalogueItemName],
            description = arbitrarySample[Option[CatalogueItemDescription]],
            variants = NonEmptyChunk.fromIterable(
              catalogueItemVariantInsert1,
              List(catalogueItemVariantInsert2),
            ),
          )
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPostResponse <- gatewayClient.catalogueItemPost[smithy.InternalServerError](
            catalogueItemPostRequest.transformInto[smithy.CatalogueItemPostRequest],
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPostResponse.code shouldBe StatusCode.Ok

          catalogueItemRowsAll <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)

          _ = catalogueItemRowsAll should have size 1

          catalogueItemRow = catalogueItemRowsAll.head

          _ = catalogueItemPostResponse.body.value shouldBe smithy.CatalogueItemPostResponse(
            catalogueItemID = catalogueItemRow.catalogueItemID.value
          )

          _ = catalogueItemRow shouldBe CatalogueItemRow(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            name = catalogueItemPostRequest.name,
            description = catalogueItemPostRequest.description,
            imageAsset = None,
            status = CatalogueItemStatus.Active,
            isArchived = false,
            createdAt = catalogueItemRow.createdAt,
            updatedAt = catalogueItemRow.updatedAt,
          )
          _ = catalogueItemRow.updatedAt.value shouldBe catalogueItemRow.createdAt.value
          _ = catalogueItemRow.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true

          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemVariantRowsAll should have size 2

          catalogueItemVariantRowsExpected = catalogueItemPostRequest.variants.toList.map { catalogueItemVariantInsert =>
            catalogueItemVariantRowsAll.find { catalogueItemVariantRow =>
              catalogueItemVariantRow == CatalogueItemVariantRow(
                organizationID = organizationUserRow.organizationID,
                catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID,
                catalogueItemID = catalogueItemRow.catalogueItemID,
                sku = catalogueItemVariantInsert.sku,
                label = catalogueItemVariantInsert.label,
                description = catalogueItemVariantInsert.description,
                attributes = catalogueItemVariantInsert.attributes,
                price = catalogueItemVariantInsert.price,
                sellingUnit = catalogueItemVariantInsert.sellingUnit,
                status = CatalogueItemVariantStatus.Active,
                isArchived = false,
                createdAt = catalogueItemRow.createdAt,
                updatedAt = catalogueItemRow.updatedAt,
              )
            }.value
          }

          _ = catalogueItemVariantRowsAll should contain theSameElementsAs catalogueItemVariantRowsExpected
        } yield ()
      }

      "fail with a ValidationError when the catalogue item has no variants" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemPostRequest = smithy.CatalogueItemPostRequest(
            name = arbitrarySample[CatalogueItemName].value,
            description = arbitrarySample[Option[CatalogueItemDescription]].map(_.value),
            variants = Nil,
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPostResponse <- gatewayClient.catalogueItemPost[smithy.ValidationError](
            catalogueItemPostRequest,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPostResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/variants"))
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "fail with a ValidationError containing item and variant fields in declaration order" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemVariantInsert = arbitrarySample[CatalogueItemVariantInsert]
            .transformInto[smithy.CatalogueItemVariantInsert]
          catalogueItemPostRequest = smithy.CatalogueItemPostRequest(
            name = "",
            description = arbitrarySample[Option[CatalogueItemDescription]].map(_.value),
            variants = List(catalogueItemVariantInsert, catalogueItemVariantInsert.copy(sku = Some(""))),
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPostResponse <- gatewayClient.catalogueItemPost[smithy.ValidationError](
            catalogueItemPostRequest,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPostResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemPostResponse.body.left.value shouldBe smithy.ValidationError(invalidFields =
            List(smithy.InvalidField(path = "/name"), smithy.InvalidField(path = "/variants/1/sku"))
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "fail with a Conflict when the catalogue item name already exists in the organization" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemPostRequest = arbitrarySample[CatalogueItemPostRequest]
          catalogueItemRowExisting = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = catalogueItemPostRequest.name,
            isArchived = false,
          )
          catalogueItemVariantRowExisting = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRowExisting.catalogueItemID,
            sku = None,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRowExisting))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRowExisting))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPostResponse <- gatewayClient.catalogueItemPost[smithy.Conflict](
            catalogueItemPostRequest.transformInto[smithy.CatalogueItemPostRequest],
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPostResponse.code shouldBe StatusCode.Conflict
          _ = catalogueItemPostResponse.body.left.value shouldBe smithy.Conflict(message =
            "A catalogue item with the given name already exists in this organization"
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRowExisting)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRowExisting)
        } yield ()
      }

      "fail with a Conflict when the catalogue item variant SKU already exists in the organization" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemVariantSkuConflicting = arbitrarySample[CatalogueItemVariantSku]
            catalogueItemName                  = CatalogueItemName.assume("item-new")
            catalogueItemNameExisting          = CatalogueItemName.assume("item-existing")
            catalogueItemPostRequest           = CatalogueItemPostRequest(
              name = catalogueItemName,
              description = arbitrarySample[Option[CatalogueItemDescription]],
              variants = NonEmptyChunk(
                arbitrarySample[CatalogueItemVariantInsert].copy(sku = Some(catalogueItemVariantSkuConflicting))
              ),
            )
            catalogueItemRowExisting = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = catalogueItemNameExisting,
              isArchived = false,
            )
            catalogueItemVariantRowExisting = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowExisting.catalogueItemID,
              sku = Some(catalogueItemVariantSkuConflicting),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRowExisting))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRowExisting))
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPostResponse <- gatewayClient.catalogueItemPost[smithy.Conflict](
              catalogueItemPostRequest.transformInto[smithy.CatalogueItemPostRequest],
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPostResponse.code shouldBe StatusCode.Conflict
            _ = catalogueItemPostResponse.body.left.value shouldBe smithy.Conflict(message =
              "A catalogue item variant with the given SKU already exists in this organization"
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRowExisting)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRowExisting)
          } yield ()
      }

      "fail with a Conflict when two of the item's variants share a label and store nothing" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemVariantLabel = CatalogueItemVariantLabel.assume("500 ml")
          catalogueItemPostRequest  = CatalogueItemPostRequest(
            name = CatalogueItemName.assume("item-new"),
            description = arbitrarySample[Option[CatalogueItemDescription]],
            variants = NonEmptyChunk(
              arbitrarySample[CatalogueItemVariantInsert].copy(label = Some(catalogueItemVariantLabel)),
              arbitrarySample[CatalogueItemVariantInsert].copy(label = Some(catalogueItemVariantLabel)),
            ),
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPostResponse <- gatewayClient.catalogueItemPost[smithy.Conflict](
            catalogueItemPostRequest.transformInto[smithy.CatalogueItemPostRequest],
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPostResponse.code shouldBe StatusCode.Conflict
          _ = catalogueItemPostResponse.body.left.value shouldBe smithy.Conflict(message =
            "A catalogue item variant with the given label already exists for this catalogue item"
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }
    }

    "POST /catalogue/item/batch" should {
      "successfully insert catalogue items and return their IDs in request order" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemVariantSku1 =
            arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("batch-sku1"))))
          catalogueItemVariantSku2 =
            arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("batch-sku2"))))
          catalogueItemVariantSku3 =
            arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("batch-sku3"))))
          catalogueItemVariantInsert1 = arbitrarySample[CatalogueItemVariantInsert]
            .copy(sku = catalogueItemVariantSku1)
          catalogueItemVariantInsert2 = arbitrarySample[CatalogueItemVariantInsert]
            .copy(sku = catalogueItemVariantSku2)
          catalogueItemVariantInsert3 = arbitrarySample[CatalogueItemVariantInsert]
            .copy(sku = catalogueItemVariantSku3)
          catalogueItemPostRequest1 = CatalogueItemPostRequest(
            name = CatalogueItemName.assume("batch-item1"),
            description = arbitrarySample[Option[CatalogueItemDescription]],
            variants = NonEmptyChunk.fromIterable(
              catalogueItemVariantInsert1,
              List(catalogueItemVariantInsert2),
            ),
          )
          catalogueItemPostRequest2 = CatalogueItemPostRequest(
            name = CatalogueItemName.assume("batch-item2"),
            description = arbitrarySample[Option[CatalogueItemDescription]],
            variants = NonEmptyChunk(catalogueItemVariantInsert3),
          )
          catalogueItemBatchPostRequest = CatalogueItemBatchPostRequest(
            NonEmptyChunk.fromIterable(catalogueItemPostRequest1, List(catalogueItemPostRequest2))
          )
          instantNow = Instant.now.truncatedTo(ChronoUnit.MILLIS)

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemBatchPostResponse <- gatewayClient.catalogueItemBatchPost[smithy.InternalServerError](
            catalogueItemBatchPostRequest.transformInto[smithy.CatalogueItemBatchPostRequest],
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemBatchPostResponse.code shouldBe StatusCode.Ok

          catalogueItemRowsAll <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)

          _ = catalogueItemRowsAll should have size 2

          catalogueItemRow1 = catalogueItemRowsAll.find(_.name == catalogueItemPostRequest1.name).value
          catalogueItemRow2 = catalogueItemRowsAll.find(_.name == catalogueItemPostRequest2.name).value

          _ = catalogueItemBatchPostResponse.body.value shouldBe smithy.CatalogueItemBatchPostResponse(
            catalogueItemIDs = List(catalogueItemRow1.catalogueItemID.value, catalogueItemRow2.catalogueItemID.value)
          )

          _ = catalogueItemRow1 shouldBe CatalogueItemRow(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow1.catalogueItemID,
            name = catalogueItemPostRequest1.name,
            description = catalogueItemPostRequest1.description,
            imageAsset = None,
            status = CatalogueItemStatus.Active,
            isArchived = false,
            createdAt = catalogueItemRow1.createdAt,
            updatedAt = catalogueItemRow1.updatedAt,
          )
          _ = catalogueItemRow1.updatedAt.value shouldBe catalogueItemRow1.createdAt.value
          _ = catalogueItemRow1.createdAt.value.isAfter(instantNow.minusSeconds(60)) shouldBe true

          _ = catalogueItemRow2 shouldBe CatalogueItemRow(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow2.catalogueItemID,
            name = catalogueItemPostRequest2.name,
            description = catalogueItemPostRequest2.description,
            imageAsset = None,
            status = CatalogueItemStatus.Active,
            isArchived = false,
            createdAt = catalogueItemRow2.createdAt,
            updatedAt = catalogueItemRow2.updatedAt,
          )
          _ = catalogueItemRow2.createdAt.value shouldBe catalogueItemRow1.createdAt.value
          _ = catalogueItemRow2.updatedAt.value shouldBe catalogueItemRow1.createdAt.value

          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemVariantRowsAll should have size 3

          catalogueItemVariantInserts = List(
            (
              catalogueItemID = catalogueItemRow1.catalogueItemID,
              catalogueItemVariantInsert = catalogueItemVariantInsert1,
            ),
            (
              catalogueItemID = catalogueItemRow1.catalogueItemID,
              catalogueItemVariantInsert = catalogueItemVariantInsert2,
            ),
            (
              catalogueItemID = catalogueItemRow2.catalogueItemID,
              catalogueItemVariantInsert = catalogueItemVariantInsert3,
            ),
          )
          catalogueItemVariantRowsExpected = catalogueItemVariantInserts.map {
            case (catalogueItemID, catalogueItemVariantInsert) =>
              catalogueItemVariantRowsAll.find { catalogueItemVariantRow =>
                catalogueItemVariantRow == CatalogueItemVariantRow(
                  organizationID = organizationUserRow.organizationID,
                  catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID,
                  catalogueItemID = catalogueItemID,
                  sku = catalogueItemVariantInsert.sku,
                  label = catalogueItemVariantInsert.label,
                  description = catalogueItemVariantInsert.description,
                  attributes = catalogueItemVariantInsert.attributes,
                  price = catalogueItemVariantInsert.price,
                  sellingUnit = catalogueItemVariantInsert.sellingUnit,
                  status = CatalogueItemVariantStatus.Active,
                  isArchived = false,
                  createdAt = catalogueItemRow1.createdAt,
                  updatedAt = catalogueItemRow1.updatedAt,
                )
              }.value
          }

          _ = catalogueItemVariantRowsAll should contain theSameElementsAs catalogueItemVariantRowsExpected
        } yield ()
      }

      "fail with a ValidationError when the batch has no catalogue items" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemBatchPostRequest = smithy.CatalogueItemBatchPostRequest(catalogueItems = Nil)

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemBatchPostResponse <- gatewayClient.catalogueItemBatchPost[smithy.ValidationError](
            catalogueItemBatchPostRequest,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemBatchPostResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemBatchPostResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/catalogueItems"))
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "fail with a ValidationError containing accumulated catalogue item fields" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemPostRequestValid1    = arbitrarySample[smithy.CatalogueItemPostRequest]
          catalogueItemPostRequestInvalid1  = arbitrarySample[smithy.CatalogueItemPostRequest].copy(name = "")
          catalogueItemPostRequestValid2    = arbitrarySample[smithy.CatalogueItemPostRequest]
          catalogueItemVariantInsertInvalid = arbitrarySample[smithy.CatalogueItemVariantInsert]
            .copy(sku = Some(""))
          catalogueItemPostRequestInvalid2 = smithy.CatalogueItemPostRequest(
            name = arbitrarySample[CatalogueItemName].value,
            description = arbitrarySample[Option[CatalogueItemDescription]].map(_.value),
            variants = List(arbitrarySample[smithy.CatalogueItemVariantInsert], catalogueItemVariantInsertInvalid),
          )
          catalogueItemBatchPostRequest = smithy.CatalogueItemBatchPostRequest(
            catalogueItems = List(
              catalogueItemPostRequestValid1,
              catalogueItemPostRequestInvalid1,
              catalogueItemPostRequestValid2,
              catalogueItemPostRequestInvalid2,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemBatchPostResponse <- gatewayClient.catalogueItemBatchPost[smithy.ValidationError](
            catalogueItemBatchPostRequest,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemBatchPostResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemBatchPostResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(
              smithy.InvalidField(path = "/catalogueItems/1/name"),
              smithy.InvalidField(path = "/catalogueItems/3/variants/1/sku"),
            )
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "fail with a Conflict and roll back the batch when a catalogue item name already exists" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRowExisting = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("existing-item"),
              isArchived = false,
            )
            catalogueItemVariantRowExisting = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowExisting.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("existing-sku")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRowExisting))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRowExisting))
            )

            catalogueItemPostRequest1 = CatalogueItemPostRequest(
              name = CatalogueItemName.assume("batch-item1"),
              description = arbitrarySample[Option[CatalogueItemDescription]],
              variants = NonEmptyChunk(
                arbitrarySample[CatalogueItemVariantInsert]
                  .copy(sku = Some(CatalogueItemVariantSku.assume("batch-sku1")))
              ),
            )
            catalogueItemPostRequest2 = CatalogueItemPostRequest(
              name = catalogueItemRowExisting.name,
              description = arbitrarySample[Option[CatalogueItemDescription]],
              variants = NonEmptyChunk(
                arbitrarySample[CatalogueItemVariantInsert]
                  .copy(sku = Some(CatalogueItemVariantSku.assume("batch-sku2")))
              ),
            )
            catalogueItemBatchPostRequest = CatalogueItemBatchPostRequest(
              NonEmptyChunk.fromIterable(catalogueItemPostRequest1, List(catalogueItemPostRequest2))
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemBatchPostResponse <- gatewayClient.catalogueItemBatchPost[smithy.Conflict](
              catalogueItemBatchPostRequest.transformInto[smithy.CatalogueItemBatchPostRequest],
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemBatchPostResponse.code shouldBe StatusCode.Conflict
            _ = catalogueItemBatchPostResponse.body.left.value shouldBe smithy.Conflict(message =
              "A catalogue item with the given name already exists in this organization"
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRowExisting)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRowExisting)
          } yield ()
      }

      "fail with a Conflict and roll back the batch when a variant SKU is duplicated across items" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemVariantSkuDuplicated = CatalogueItemVariantSku.assume("duplicated-sku")
            catalogueItemPostRequest1         = CatalogueItemPostRequest(
              name = CatalogueItemName.assume("batch-item1"),
              description = arbitrarySample[Option[CatalogueItemDescription]],
              variants = NonEmptyChunk(
                arbitrarySample[CatalogueItemVariantInsert].copy(sku = Some(catalogueItemVariantSkuDuplicated))
              ),
            )
            catalogueItemPostRequest2 = CatalogueItemPostRequest(
              name = CatalogueItemName.assume("batch-item2"),
              description = arbitrarySample[Option[CatalogueItemDescription]],
              variants = NonEmptyChunk(
                arbitrarySample[CatalogueItemVariantInsert].copy(sku = Some(catalogueItemVariantSkuDuplicated))
              ),
            )
            catalogueItemBatchPostRequest = CatalogueItemBatchPostRequest(
              NonEmptyChunk.fromIterable(catalogueItemPostRequest1, List(catalogueItemPostRequest2))
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemBatchPostResponse <- gatewayClient.catalogueItemBatchPost[smithy.Conflict](
              catalogueItemBatchPostRequest.transformInto[smithy.CatalogueItemBatchPostRequest],
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemBatchPostResponse.code shouldBe StatusCode.Conflict
            _ = catalogueItemBatchPostResponse.body.left.value shouldBe smithy.Conflict(message =
              "A catalogue item variant with the given SKU already exists in this organization"
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe Nil
            _ = catalogueItemVariantRowsAll shouldBe Nil
          } yield ()
      }

      "fail with a Conflict and roll back the batch when two variants of one item share a label" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemVariantLabel     = CatalogueItemVariantLabel.assume("500 ml")
            catalogueItemBatchPostRequest = CatalogueItemBatchPostRequest(
              NonEmptyChunk(
                CatalogueItemPostRequest(
                  name = CatalogueItemName.assume("item-one"),
                  description = arbitrarySample[Option[CatalogueItemDescription]],
                  variants = NonEmptyChunk(arbitrarySample[CatalogueItemVariantInsert]),
                ),
                CatalogueItemPostRequest(
                  name = CatalogueItemName.assume("item-two"),
                  description = arbitrarySample[Option[CatalogueItemDescription]],
                  variants = NonEmptyChunk(
                    arbitrarySample[CatalogueItemVariantInsert].copy(label = Some(catalogueItemVariantLabel)),
                    arbitrarySample[CatalogueItemVariantInsert].copy(label = Some(catalogueItemVariantLabel)),
                  ),
                ),
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemBatchPostResponse <- gatewayClient.catalogueItemBatchPost[smithy.Conflict](
              catalogueItemBatchPostRequest.transformInto[smithy.CatalogueItemBatchPostRequest],
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemBatchPostResponse.code shouldBe StatusCode.Conflict
            _ = catalogueItemBatchPostResponse.body.left.value shouldBe smithy.Conflict(message =
              "A catalogue item variant with the given label already exists for this catalogue item"
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe Nil
            _ = catalogueItemVariantRowsAll shouldBe Nil
          } yield ()
      }
    }

    "PUT /catalogue/item/{catalogueItemID}" should {
      "successfully update a catalogue item's name" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          instantSeeded    = Instant.now.truncatedTo(ChronoUnit.MILLIS).minusSeconds(60)
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            createdAt = CreatedAt(instantSeeded),
            updatedAt = UpdatedAt(instantSeeded),
            organizationID = organizationUserRow.organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          catalogueItemPutRequest = CatalogueItemPutRequest(
            name = Some(arbitrarySample[CatalogueItemName]),
            description = None,
            status = None,
            variantsUpdate = Nil,
            variantsInsert = Nil,
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
            catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPutResponse.code shouldBe StatusCode.NoContent
          _ = catalogueItemPutResponse.body.value shouldBe ()

          catalogueItemRowsAll <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)

          _ = catalogueItemRowsAll should have size 1

          catalogueItemRowUpdated = catalogueItemRowsAll.head

          _ = catalogueItemRowUpdated shouldBe catalogueItemRow.copy(
            name = catalogueItemPutRequest.name.value,
            updatedAt = catalogueItemRowUpdated.updatedAt,
          )
          _ = catalogueItemRowUpdated.name shouldNot equal(catalogueItemRow.name)
          _ = catalogueItemRowUpdated.updatedAt shouldNot equal(catalogueItemRow.updatedAt)

          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "successfully clear a catalogue item's description" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          instantSeeded    = Instant.now.truncatedTo(ChronoUnit.MILLIS).minusSeconds(60)
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            createdAt = CreatedAt(instantSeeded),
            updatedAt = UpdatedAt(instantSeeded),
            organizationID = organizationUserRow.organizationID,
            description = Some(arbitrarySample[CatalogueItemDescription]),
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          catalogueItemPutRequest = CatalogueItemPutRequest(
            name = None,
            description = Some(None),
            status = None,
            variantsUpdate = Nil,
            variantsInsert = Nil,
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
            catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPutResponse.code shouldBe StatusCode.NoContent
          _ = catalogueItemPutResponse.body.value shouldBe ()

          catalogueItemRowsAll <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)

          _ = catalogueItemRowsAll should have size 1

          catalogueItemRowUpdated = catalogueItemRowsAll.head

          _ = catalogueItemRowUpdated shouldBe catalogueItemRow.copy(
            description = None,
            updatedAt = catalogueItemRowUpdated.updatedAt,
          )
          _ = catalogueItemRowUpdated.updatedAt shouldNot equal(catalogueItemRow.updatedAt)

          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "successfully swap the labels of two variants in one update, judged on its end result" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = CatalogueItemName.assume("item"),
            isArchived = false,
          )
          catalogueItemVariantRow500ml = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            label = Some(CatalogueItemVariantLabel.assume("500 ml")),
            isArchived = false,
          )
          catalogueItemVariantRow1L = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            label = Some(CatalogueItemVariantLabel.assume("1 L")),
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow500ml, catalogueItemVariantRow1L)
            )
          )

          catalogueItemPutRequestSmithy = smithy.CatalogueItemPutRequest(
            variantsUpdate = List(
              smithy.CatalogueItemVariantUpdate(
                catalogueItemVariantID = catalogueItemVariantRow500ml.catalogueItemVariantID.value,
                label = Some(Nullable.Value("1 L")),
              ),
              smithy.CatalogueItemVariantUpdate(
                catalogueItemVariantID = catalogueItemVariantRow1L.catalogueItemVariantID.value,
                label = Some(Nullable.Value("500 ml")),
              ),
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
            catalogueItemPutRequestSmithy,
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPutResponse.code shouldBe StatusCode.NoContent

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          catalogueItemRowUpdated = catalogueItemRowsAll.head

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow.copy(updatedAt = catalogueItemRowUpdated.updatedAt))
          _ = catalogueItemVariantRowsAll should contain theSameElementsAs List(
            catalogueItemVariantRow500ml.copy(
              label = Some(CatalogueItemVariantLabel.assume("1 L")),
              updatedAt = catalogueItemRowUpdated.updatedAt,
            ),
            catalogueItemVariantRow1L.copy(
              label = Some(CatalogueItemVariantLabel.assume("500 ml")),
              updatedAt = catalogueItemRowUpdated.updatedAt,
            ),
          )
        } yield ()
      }

      "successfully swap the SKUs of two variants in one update, judged on its end result" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = CatalogueItemName.assume("item"),
            isArchived = false,
          )
          catalogueItemVariantRowAB1 = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = Some(CatalogueItemVariantSku.assume("AB-1")),
            isArchived = false,
          )
          catalogueItemVariantRowAB2 = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = Some(CatalogueItemVariantSku.assume("AB-2")),
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRowAB1, catalogueItemVariantRowAB2)
            )
          )

          catalogueItemPutRequestSmithy = smithy.CatalogueItemPutRequest(
            variantsUpdate = List(
              smithy.CatalogueItemVariantUpdate(
                catalogueItemVariantID = catalogueItemVariantRowAB1.catalogueItemVariantID.value,
                sku = Some(Nullable.Value("AB-2")),
              ),
              smithy.CatalogueItemVariantUpdate(
                catalogueItemVariantID = catalogueItemVariantRowAB2.catalogueItemVariantID.value,
                sku = Some(Nullable.Value("AB-1")),
              ),
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.Conflict](
            catalogueItemPutRequestSmithy,
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPutResponse.code shouldBe StatusCode.NoContent

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          catalogueItemRowUpdated = catalogueItemRowsAll.head

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow.copy(updatedAt = catalogueItemRowUpdated.updatedAt))
          _ = catalogueItemVariantRowsAll should contain theSameElementsAs List(
            catalogueItemVariantRowAB1.copy(
              sku = Some(CatalogueItemVariantSku.assume("AB-2")),
              updatedAt = catalogueItemRowUpdated.updatedAt,
            ),
            catalogueItemVariantRowAB2.copy(
              sku = Some(CatalogueItemVariantSku.assume("AB-1")),
              updatedAt = catalogueItemRowUpdated.updatedAt,
            ),
          )
        } yield ()
      }

      "fail with a ValidationError containing item and variant fields in declaration order" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = CatalogueItemName.assume("item-validation"),
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = Some(CatalogueItemVariantSku.assume("sku-validation")),
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          catalogueItemVariantUpdateInvalid = arbitrarySample[smithy.CatalogueItemVariantUpdate].copy(
            catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID.value,
            sku = Some(Nullable.Value("")),
            label = Some(Nullable.Value("")),
            description = Some(Nullable.Value("")),
            attributes = Some(Map("" -> "")),
            price = Some(
              Nullable.Value(
                smithy.CatalogueItemVariantPrice(
                  BigDecimal("-1"),
                  arbitrarySample[Currency].transformInto[smithy.Currency],
                )
              )
            ),
            sellingUnit = Some(
              smithy.CatalogueItemVariantSaleUnit(
                smithy.CatalogueItemVariantQuantity(
                  BigDecimal(0),
                  arbitrarySample[CatalogueItemVariantUnit].transformInto[smithy.CatalogueItemVariantUnit],
                ),
                None,
                None,
              )
            ),
            status = None,
          )
          catalogueItemVariantInsertInvalid = arbitrarySample[smithy.CatalogueItemVariantInsert]
            .copy(sku = Some(""))
          catalogueItemPutRequest = smithy.CatalogueItemPutRequest(
            name = Some(""),
            description = Some(Nullable.Value("")),
            variantsUpdate = List(catalogueItemVariantUpdateInvalid),
            variantsInsert = List(catalogueItemVariantInsertInvalid),
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.ValidationError](
            catalogueItemPutRequest,
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemPutResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemPutResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(
              smithy.InvalidField(path = "/name"),
              smithy.InvalidField(path = "/description"),
              smithy.InvalidField(path = "/variantsUpdate/0/sku"),
              smithy.InvalidField(path = "/variantsUpdate/0/label"),
              smithy.InvalidField(path = "/variantsUpdate/0/description"),
              smithy.InvalidField(path = "/variantsUpdate/0/attributes/"),
              smithy.InvalidField(path = "/variantsUpdate/0/attributes/"),
              smithy.InvalidField(path = "/variantsUpdate/0/price/amount"),
              smithy.InvalidField(path = "/variantsUpdate/0/sellingUnit/quantity/value"),
              smithy.InvalidField(path = "/variantsInsert/0/sku"),
            )
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "fail with a Conflict and roll back the update when the catalogue item name already exists" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-name-update-target"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-name-update-target")),
              isArchived = false,
            )
            catalogueItemRowConflicting = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-name-conflicting"),
              isArchived = false,
            )
            catalogueItemVariantRowConflicting = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowConflicting.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-name-conflicting")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow, catalogueItemRowConflicting))
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowConflicting)
              )
            )

            catalogueItemVariantUpdate = CatalogueItemVariantUpdate(
              catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID,
              sku = None,
              label = Some(Some(CatalogueItemVariantLabel.assume("label-should-roll-back"))),
              description = None,
              attributes = None,
              price = None,
              sellingUnit = None,
              status = None,
            )
            catalogueItemPutRequest = CatalogueItemPutRequest(
              name = Some(catalogueItemRowConflicting.name),
              description = None,
              status = None,
              variantsUpdate = List(catalogueItemVariantUpdate),
              variantsInsert = Nil,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.Conflict](
              catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.Conflict
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.Conflict(message =
              "A catalogue item with the given name already exists in this organization"
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll.toSet shouldBe Set(catalogueItemRow, catalogueItemRowConflicting)
            _ = catalogueItemVariantRowsAll.toSet shouldBe
              Set(catalogueItemVariantRow, catalogueItemVariantRowConflicting)
          } yield ()
      }

      "fail with a Conflict and roll back the update when the catalogue item variant SKU already exists" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-sku-update-target"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-update-target")),
              isArchived = false,
            )
            catalogueItemRowConflicting = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-sku-conflicting"),
              isArchived = false,
            )
            catalogueItemVariantRowConflicting = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowConflicting.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-conflicting")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow, catalogueItemRowConflicting))
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowConflicting)
              )
            )

            catalogueItemVariantUpdate = CatalogueItemVariantUpdate(
              catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID,
              sku = Some(catalogueItemVariantRowConflicting.sku),
              label = None,
              description = None,
              attributes = None,
              price = None,
              sellingUnit = None,
              status = None,
            )
            catalogueItemPutRequest = CatalogueItemPutRequest(
              name = Some(CatalogueItemName.assume("item-sku-parent-should-roll-back")),
              description = None,
              status = None,
              variantsUpdate = List(catalogueItemVariantUpdate),
              variantsInsert = Nil,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.Conflict](
              catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.Conflict
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.Conflict(message =
              "A catalogue item variant with the given SKU already exists in this organization"
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll.toSet shouldBe Set(catalogueItemRow, catalogueItemRowConflicting)
            _ = catalogueItemVariantRowsAll.toSet shouldBe
              Set(catalogueItemVariantRow, catalogueItemVariantRowConflicting)
          } yield ()
      }

      "fail with a Conflict and roll back the update when an existing variant is relabelled to a sibling's label" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item"),
              isArchived = false,
            )
            catalogueItemVariantRow500ml = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              label = Some(CatalogueItemVariantLabel.assume("500 ml")),
              isArchived = false,
            )
            catalogueItemVariantRow1L = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              label = Some(CatalogueItemVariantLabel.assume("1 L")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow500ml, catalogueItemVariantRow1L)
              )
            )

            catalogueItemPutRequestSmithy = smithy.CatalogueItemPutRequest(
              name = Some("item-renamed"),
              variantsUpdate = List(
                smithy.CatalogueItemVariantUpdate(
                  catalogueItemVariantID = catalogueItemVariantRow1L.catalogueItemVariantID.value,
                  label = Some(Nullable.Value("500 ml")),
                )
              ),
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.Conflict](
              catalogueItemPutRequestSmithy,
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.Conflict
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.Conflict(message =
              "A catalogue item variant with the given label already exists for this catalogue item"
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll should contain theSameElementsAs List(
              catalogueItemVariantRow500ml,
              catalogueItemVariantRow1L,
            )
          } yield ()
      }

      "fail with an InternalServerError and roll back the update when a catalogue item variant does not exist" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-missing-variant"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-missing-variant-sibling")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
            )

            catalogueItemVariantUpdate = arbitrarySample[CatalogueItemVariantUpdate]
            catalogueItemPutRequest    = CatalogueItemPutRequest(
              name = Some(CatalogueItemName.assume("item-name-should-roll-back")),
              description = None,
              status = None,
              variantsUpdate = List(catalogueItemVariantUpdate),
              variantsInsert = Nil,
            )

            _ = catalogueItemVariantUpdate.catalogueItemVariantID shouldNot equal(
              catalogueItemVariantRow.catalogueItemVariantID
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
              catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.InternalServerError
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.InternalServerError()

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
          } yield ()
      }

      "fail with an InternalServerError and roll back the update when a catalogue item variant is archived" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-archived-variant"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-archived-variant-sibling")),
              isArchived = false,
            )
            catalogueItemVariantRowArchived = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-archived-variant")),
              isArchived = true,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowArchived)
              )
            )

            catalogueItemVariantUpdate = arbitrarySample[CatalogueItemVariantUpdate].copy(
              catalogueItemVariantID = catalogueItemVariantRowArchived.catalogueItemVariantID
            )
            catalogueItemPutRequest = CatalogueItemPutRequest(
              name = Some(CatalogueItemName.assume("item-name-should-roll-back")),
              description = None,
              status = None,
              variantsUpdate = List(catalogueItemVariantUpdate),
              variantsInsert = Nil,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
              catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.InternalServerError
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.InternalServerError()

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll.toSet shouldBe
              Set(catalogueItemVariantRow, catalogueItemVariantRowArchived)
          } yield ()
      }

      "fail with an InternalServerError and roll back the update when a variant belongs to another catalogue item" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-variant-parent-target"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-variant-parent-target")),
              isArchived = false,
            )
            catalogueItemRowOther = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-variant-parent-other"),
              isArchived = false,
            )
            catalogueItemVariantRowOther = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowOther.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-variant-parent-other")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow, catalogueItemRowOther))
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowOther)
              )
            )

            catalogueItemVariantUpdate = arbitrarySample[CatalogueItemVariantUpdate].copy(
              catalogueItemVariantID = catalogueItemVariantRowOther.catalogueItemVariantID
            )
            catalogueItemPutRequest = CatalogueItemPutRequest(
              name = Some(CatalogueItemName.assume("item-name-should-roll-back")),
              description = None,
              status = None,
              variantsUpdate = List(catalogueItemVariantUpdate),
              variantsInsert = Nil,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
              catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.InternalServerError
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.InternalServerError()

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll.toSet shouldBe Set(catalogueItemRow, catalogueItemRowOther)
            _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowOther)
          } yield ()
      }

      "fail with an InternalServerError and roll back the update when a variant belongs to another organization" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationIDForeign  = arbitrarySample[OrganizationID]
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ = organizationIDForeign shouldNot equal(organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-variant-organization-target"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-variant-organization-target")),
              isArchived = false,
            )
            catalogueItemRowForeign = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationIDForeign,
              name = CatalogueItemName.assume("item-variant-organization-other"),
              isArchived = false,
            )
            catalogueItemVariantRowForeign = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationIDForeign,
              catalogueItemID = catalogueItemRowForeign.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-variant-organization-other")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow, catalogueItemRowForeign))
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowForeign)
              )
            )

            catalogueItemVariantUpdate = arbitrarySample[CatalogueItemVariantUpdate].copy(
              catalogueItemVariantID = catalogueItemVariantRowForeign.catalogueItemVariantID
            )
            catalogueItemPutRequest = CatalogueItemPutRequest(
              name = Some(CatalogueItemName.assume("item-name-should-roll-back")),
              description = None,
              status = None,
              variantsUpdate = List(catalogueItemVariantUpdate),
              variantsInsert = Nil,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
              catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.InternalServerError
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.InternalServerError()

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll.toSet shouldBe Set(catalogueItemRow, catalogueItemRowForeign)
            _ = catalogueItemVariantRowsAll.toSet shouldBe
              Set(catalogueItemVariantRow, catalogueItemVariantRowForeign)
          } yield ()
      }

      "fail with an InternalServerError and roll back the update when a catalogue item variant ID is repeated" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-repeated-variant"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(CatalogueItemVariantSku.assume("sku-repeated-variant")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
            )

            catalogueItemVariantUpdate = arbitrarySample[CatalogueItemVariantUpdate]
              .copy(catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID)
            catalogueItemPutRequest = CatalogueItemPutRequest(
              name = Some(CatalogueItemName.assume("item-name-should-roll-back")),
              description = None,
              status = None,
              variantsUpdate = List(catalogueItemVariantUpdate, catalogueItemVariantUpdate),
              variantsInsert = Nil,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemPutResponse <- gatewayClient.catalogueItemPut[smithy.InternalServerError](
              catalogueItemPutRequest.transformInto[smithy.CatalogueItemPutRequest],
              catalogueItemRow.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemPutResponse.code shouldBe StatusCode.InternalServerError
            _ = catalogueItemPutResponse.body.left.value shouldBe smithy.InternalServerError()

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
          } yield ()
      }
    }

    "PUT /catalogue/item/{catalogueItemID}/archive" should {
      "successfully archive a catalogue item and its variants" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          instantSeeded    = Instant.now.truncatedTo(ChronoUnit.MILLIS).minusSeconds(60)
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            createdAt = CreatedAt(instantSeeded),
            updatedAt = UpdatedAt(instantSeeded),
            organizationID = organizationUserRow.organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemArchivePutResponse <- gatewayClient.catalogueItemArchivePut[smithy.InternalServerError](
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemArchivePutResponse.code shouldBe StatusCode.NoContent
          _ = catalogueItemArchivePutResponse.body.value shouldBe ()

          catalogueItemRowsAll <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)

          _ = catalogueItemRowsAll should have size 1

          catalogueItemRowArchived = catalogueItemRowsAll.head

          _ = catalogueItemRowArchived shouldBe catalogueItemRow.copy(
            isArchived = true,
            updatedAt = catalogueItemRowArchived.updatedAt,
          )
          _ = catalogueItemRowArchived.updatedAt shouldNot equal(catalogueItemRow.updatedAt)

          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemVariantRowsAll should have size 1

          catalogueItemVariantRowArchived = catalogueItemVariantRowsAll.head

          _ = catalogueItemVariantRowArchived shouldBe catalogueItemVariantRow.copy(
            isArchived = true,
            updatedAt = catalogueItemVariantRowArchived.updatedAt,
          )
          _ = catalogueItemVariantRowArchived.updatedAt shouldBe catalogueItemRowArchived.updatedAt
        } yield ()
      }
    }

    "PUT /catalogue/item/{catalogueItemID}/variant/{catalogueItemVariantID}/archive" should {
      "successfully archive a catalogue item variant" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            isArchived = false,
          )
          catalogueItemVariantSku =
            arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("sku-archive"))))
          catalogueItemVariantSkuSibling =
            arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("sku-archive-sibling"))))
          instantSeeded           = Instant.now.truncatedTo(ChronoUnit.MILLIS).minusSeconds(60)
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            createdAt = CreatedAt(instantSeeded),
            updatedAt = UpdatedAt(instantSeeded),
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = catalogueItemVariantSku,
            isArchived = false,
          )
          catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = catalogueItemVariantSkuSibling,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemVariantArchivePutResponse <- gatewayClient
            .catalogueItemVariantArchivePut[smithy.InternalServerError](
              catalogueItemRow.catalogueItemID,
              catalogueItemVariantRow.catalogueItemVariantID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

          _ = catalogueItemVariantArchivePutResponse.code shouldBe StatusCode.NoContent
          _ = catalogueItemVariantArchivePutResponse.body.value shouldBe ()

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll should have size 2

          catalogueItemVariantRowArchived = catalogueItemVariantRowsAll
            .find(_.catalogueItemVariantID == catalogueItemVariantRow.catalogueItemVariantID)
            .value
          catalogueItemVariantRowSiblingUnchanged = catalogueItemVariantRowsAll
            .find(_.catalogueItemVariantID == catalogueItemVariantRowSibling.catalogueItemVariantID)
            .value

          _ = catalogueItemVariantRowArchived shouldBe catalogueItemVariantRow.copy(
            isArchived = true,
            updatedAt = catalogueItemVariantRowArchived.updatedAt,
          )
          _ = catalogueItemVariantRowArchived.updatedAt shouldNot equal(catalogueItemVariantRow.updatedAt)

          _ = catalogueItemVariantRowSiblingUnchanged shouldBe catalogueItemVariantRowSibling
        } yield ()
      }

      "fail with a Forbidden when the variant is the last non-archived variant" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemVariantArchivePutResponse <- gatewayClient.catalogueItemVariantArchivePut[smithy.Forbidden](
            catalogueItemRow.catalogueItemID,
            catalogueItemVariantRow.catalogueItemVariantID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemVariantArchivePutResponse.code shouldBe StatusCode.Forbidden
          _ = catalogueItemVariantArchivePutResponse.body.left.value shouldBe smithy.Forbidden()

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }
    }

    "GET /catalogue/item/{catalogueItemID}" should {
      "successfully return a catalogue item with its non-archived variants" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            imageAsset = None,
            isArchived = false,
          )
          catalogueItemVariantSku =
            arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("sku-detail"))))
          catalogueItemVariantSkuArchived =
            arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("sku-detail-archived"))))
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = catalogueItemVariantSku,
            isArchived = false,
          )
          catalogueItemVariantRowArchived = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = catalogueItemVariantSkuArchived,
            isArchived = true,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow, catalogueItemVariantRowArchived)
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemGetResponse <- gatewayClient.catalogueItemGet[smithy.InternalServerError](
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemGetResponse.body.value shouldBe smithy.CatalogueItemGetResponse(
            catalogueItemID = catalogueItemRow.catalogueItemID.value,
            name = catalogueItemRow.name.value,
            description = catalogueItemRow.description.map(_.value),
            status = catalogueItemRow.status.transformInto[smithy.CatalogueItemStatus],
            imageNormalizedUrl = None,
            variants = List(
              smithy.CatalogueItemVariant(
                catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID.value,
                sku = catalogueItemVariantRow.sku.map(_.value),
                label = catalogueItemVariantRow.label.map(_.value),
                description = catalogueItemVariantRow.description.map(_.value),
                attributes = catalogueItemVariantRow.attributes.view
                  .map((catalogueItemVariantAttributeName, catalogueItemVariantAttributeValue) =>
                    catalogueItemVariantAttributeName.value -> catalogueItemVariantAttributeValue.value
                  )
                  .toMap,
                price = catalogueItemVariantRow.price.map(catalogueItemVariantPrice =>
                  smithy.CatalogueItemVariantPrice(
                    amount = catalogueItemVariantPrice.value.amount.value,
                    currency = catalogueItemVariantPrice.value.currency.transformInto[smithy.Currency],
                  )
                ),
                sellingUnit = smithy.CatalogueItemVariantSaleUnit(
                  quantity = smithy.CatalogueItemVariantQuantity(
                    value = catalogueItemVariantRow.sellingUnit.quantity.value.value,
                    unit = catalogueItemVariantRow.sellingUnit.quantity.unit
                      .transformInto[smithy.CatalogueItemVariantUnit],
                  ),
                  perUnit = catalogueItemVariantRow.sellingUnit.perUnit.map(catalogueItemVariantPerUnit =>
                    smithy.CatalogueItemVariantPerUnit(
                      value = catalogueItemVariantPerUnit.value.value,
                      unit = catalogueItemVariantPerUnit.unit.transformInto[smithy.CatalogueItemVariantUnitPerUnit],
                    )
                  ),
                  unitSize = catalogueItemVariantRow.sellingUnit.unitSize.map(catalogueItemVariantUnitSize =>
                    smithy.CatalogueItemVariantUnitSize(
                      value = catalogueItemVariantUnitSize.value.value,
                      unit = catalogueItemVariantUnitSize.unit
                        .transformInto[smithy.CatalogueItemVariantUnitUnitSize],
                    )
                  ),
                ),
                status = catalogueItemVariantRow.status.transformInto[smithy.CatalogueItemVariantStatus],
              )
            ),
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowArchived)
        } yield ()
      }

      "successfully return a catalogue item with its image URL" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            imageAsset = Some(arbitrarySample[CatalogueItemImageAsset]),
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemGetResponse <- gatewayClient.catalogueItemGet[smithy.InternalServerError](
            catalogueItemRow.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          catalogueItemImageNormalizedUrl = catalogueItemGetResponse.body.value.imageNormalizedUrl.value

          _ = catalogueItemGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemGetResponse.body.value shouldBe smithy.CatalogueItemGetResponse(
            catalogueItemID = catalogueItemRow.catalogueItemID.value,
            name = catalogueItemRow.name.value,
            description = catalogueItemRow.description.map(_.value),
            status = catalogueItemRow.status.transformInto[smithy.CatalogueItemStatus],
            imageNormalizedUrl = Some(catalogueItemImageNormalizedUrl),
            variants = List(
              smithy.CatalogueItemVariant(
                catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID.value,
                sku = catalogueItemVariantRow.sku.map(_.value),
                label = catalogueItemVariantRow.label.map(_.value),
                description = catalogueItemVariantRow.description.map(_.value),
                attributes = catalogueItemVariantRow.attributes.view
                  .map((catalogueItemVariantAttributeName, catalogueItemVariantAttributeValue) =>
                    catalogueItemVariantAttributeName.value -> catalogueItemVariantAttributeValue.value
                  )
                  .toMap,
                price = catalogueItemVariantRow.price.map(catalogueItemVariantPrice =>
                  smithy.CatalogueItemVariantPrice(
                    amount = catalogueItemVariantPrice.value.amount.value,
                    currency = catalogueItemVariantPrice.value.currency.transformInto[smithy.Currency],
                  )
                ),
                sellingUnit = smithy.CatalogueItemVariantSaleUnit(
                  quantity = smithy.CatalogueItemVariantQuantity(
                    value = catalogueItemVariantRow.sellingUnit.quantity.value.value,
                    unit = catalogueItemVariantRow.sellingUnit.quantity.unit
                      .transformInto[smithy.CatalogueItemVariantUnit],
                  ),
                  perUnit = catalogueItemVariantRow.sellingUnit.perUnit.map(catalogueItemVariantPerUnit =>
                    smithy.CatalogueItemVariantPerUnit(
                      value = catalogueItemVariantPerUnit.value.value,
                      unit = catalogueItemVariantPerUnit.unit.transformInto[smithy.CatalogueItemVariantUnitPerUnit],
                    )
                  ),
                  unitSize = catalogueItemVariantRow.sellingUnit.unitSize.map(catalogueItemVariantUnitSize =>
                    smithy.CatalogueItemVariantUnitSize(
                      value = catalogueItemVariantUnitSize.value.value,
                      unit = catalogueItemVariantUnitSize.unit
                        .transformInto[smithy.CatalogueItemVariantUnitUnitSize],
                    )
                  ),
                ),
                status = catalogueItemVariantRow.status.transformInto[smithy.CatalogueItemVariantStatus],
              )
            ),
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "fail with an InternalServerError when the catalogue item does not exist" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemID = arbitrarySample[CatalogueItemID]

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemGetResponse <- gatewayClient.catalogueItemGet[smithy.InternalServerError](
            catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemGetResponse.code shouldBe StatusCode.InternalServerError
          _ = catalogueItemGetResponse.body.left.value shouldBe smithy.InternalServerError()

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "fail with an InternalServerError when the catalogue item is archived" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRowArchived = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            isArchived = true,
          )
          catalogueItemVariantRowArchived = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRowArchived.catalogueItemID,
            isArchived = true,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRowArchived))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRowArchived))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemGetResponse <- gatewayClient.catalogueItemGet[smithy.InternalServerError](
            catalogueItemRowArchived.catalogueItemID,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemGetResponse.code shouldBe StatusCode.InternalServerError
          _ = catalogueItemGetResponse.body.left.value shouldBe smithy.InternalServerError()

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRowArchived)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRowArchived)
        } yield ()
      }

      "fail with an InternalServerError when the catalogue item belongs to another organization" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationIDForeign  = arbitrarySample[OrganizationID]
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ = organizationIDForeign shouldNot equal(organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRowForeign = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationIDForeign,
              isArchived = false,
            )
            catalogueItemVariantRowForeign = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationIDForeign,
              catalogueItemID = catalogueItemRowForeign.catalogueItemID,
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRowForeign))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRowForeign))
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemGetResponse <- gatewayClient.catalogueItemGet[smithy.InternalServerError](
              catalogueItemRowForeign.catalogueItemID,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemGetResponse.code shouldBe StatusCode.InternalServerError
            _ = catalogueItemGetResponse.body.left.value shouldBe smithy.InternalServerError()

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRowForeign)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRowForeign)
          } yield ()
      }
    }

    "GET /catalogue/item/summary" should {
      "successfully return an empty list when the catalogue is empty" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemSummaryGetResponse <- gatewayClient.catalogueItemSummaryGet[smithy.InternalServerError](
            Nil,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemSummaryGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemSummaryGetResponse.body.value shouldBe smithy.CatalogueItemSummaryGetResponse(Nil)

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "successfully return all catalogue item summaries in item and variant order when no IDs are supplied" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            createdAtBaseline           = arbitrarySample[CreatedAt]
            createdAtOrderOffsetSeconds = 1L
            catalogueItemRow1           = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("summary-item-1"),
              imageAsset = Some(arbitrarySample[CatalogueItemImageAsset]),
              isArchived = false,
              createdAt = createdAtBaseline,
            )
            catalogueItemRow2 = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("summary-item-2"),
              imageAsset = None,
              isArchived = false,
              createdAt = CreatedAt(createdAtBaseline.value.plusSeconds(createdAtOrderOffsetSeconds)),
            )
            catalogueItemVariantRow1 = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow1.catalogueItemID,
              sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("summary-sku-1")))),
              isArchived = false,
              createdAt = createdAtBaseline,
            )
            catalogueItemVariantRow2 = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow1.catalogueItemID,
              sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("summary-sku-2")))),
              isArchived = false,
              createdAt = CreatedAt(createdAtBaseline.value.plusSeconds(createdAtOrderOffsetSeconds)),
            )
            catalogueItemVariantRow3 = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow2.catalogueItemID,
              sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("summary-sku-3")))),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow2, catalogueItemRow1))
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow3, catalogueItemVariantRow2, catalogueItemVariantRow1)
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemSummaryGetResponse <- gatewayClient.catalogueItemSummaryGet[smithy.InternalServerError](
              Nil,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            catalogueItemImageNormalizedUrl1 = catalogueItemSummaryGetResponse.body.value.catalogueItemSummaries
              .find(_.catalogueItemID == catalogueItemRow1.catalogueItemID.value)
              .flatMap(_.imageNormalizedUrl)
              .value
            catalogueItemRowsWithVariantRows = List(
              (
                catalogueItemRow = catalogueItemRow1,
                catalogueItemVariantRows = List(catalogueItemVariantRow1, catalogueItemVariantRow2),
                imageNormalizedUrl = Some(catalogueItemImageNormalizedUrl1),
              ),
              (
                catalogueItemRow = catalogueItemRow2,
                catalogueItemVariantRows = List(catalogueItemVariantRow3),
                imageNormalizedUrl = None,
              ),
            )
            catalogueItemSummariesExpected = catalogueItemRowsWithVariantRows.map {
              case (catalogueItemRow, catalogueItemVariantRows, imageNormalizedUrl) =>
                smithy.CatalogueItemSummary(
                  catalogueItemID = catalogueItemRow.catalogueItemID.value,
                  name = catalogueItemRow.name.value,
                  status = catalogueItemRow.status.transformInto[smithy.CatalogueItemStatus],
                  imageNormalizedUrl = imageNormalizedUrl,
                  variants = catalogueItemVariantRows.map(catalogueItemVariantRow =>
                    smithy.CatalogueItemVariantSummary(
                      catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID.value,
                      sku = catalogueItemVariantRow.sku.map(_.value),
                      label = catalogueItemVariantRow.label.map(_.value),
                      price = catalogueItemVariantRow.price.map(catalogueItemVariantPrice =>
                        smithy.CatalogueItemVariantPrice(
                          amount = catalogueItemVariantPrice.value.amount.value,
                          currency = catalogueItemVariantPrice.value.currency.transformInto[smithy.Currency],
                        )
                      ),
                      sellingUnit = smithy.CatalogueItemVariantSaleUnit(
                        quantity = smithy.CatalogueItemVariantQuantity(
                          value = catalogueItemVariantRow.sellingUnit.quantity.value.value,
                          unit = catalogueItemVariantRow.sellingUnit.quantity.unit
                            .transformInto[smithy.CatalogueItemVariantUnit],
                        ),
                        perUnit = catalogueItemVariantRow.sellingUnit.perUnit.map(catalogueItemVariantPerUnit =>
                          smithy.CatalogueItemVariantPerUnit(
                            value = catalogueItemVariantPerUnit.value.value,
                            unit = catalogueItemVariantPerUnit.unit
                              .transformInto[smithy.CatalogueItemVariantUnitPerUnit],
                          )
                        ),
                        unitSize = catalogueItemVariantRow.sellingUnit.unitSize.map(catalogueItemVariantUnitSize =>
                          smithy.CatalogueItemVariantUnitSize(
                            value = catalogueItemVariantUnitSize.value.value,
                            unit = catalogueItemVariantUnitSize.unit
                              .transformInto[smithy.CatalogueItemVariantUnitUnitSize],
                          )
                        ),
                      ),
                      status = catalogueItemVariantRow.status.transformInto[smithy.CatalogueItemVariantStatus],
                    )
                  ),
                )
            }

            _ = catalogueItemSummaryGetResponse.code shouldBe StatusCode.Ok
            _ = catalogueItemSummaryGetResponse.body.value shouldBe
              smithy.CatalogueItemSummaryGetResponse(catalogueItemSummariesExpected)

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll.toSet shouldBe Set(catalogueItemRow1, catalogueItemRow2)
            _ = catalogueItemVariantRowsAll.toSet shouldBe
              Set(catalogueItemVariantRow1, catalogueItemVariantRow2, catalogueItemVariantRow3)
          } yield ()
      }

      "successfully return only the selected summaries in catalogue order, ignoring duplicate and missing IDs" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            createdAtBaseline           = arbitrarySample[CreatedAt]
            createdAtOrderOffsetSeconds = 1L
            catalogueItemRow1           = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("selected-item-1"),
              imageAsset = None,
              isArchived = false,
              createdAt = createdAtBaseline,
            )
            catalogueItemRow2 = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("selected-item-2"),
              imageAsset = None,
              isArchived = false,
              createdAt = CreatedAt(createdAtBaseline.value.plusSeconds(createdAtOrderOffsetSeconds)),
            )
            catalogueItemRowUnselected = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("selected-item-unselected"),
              imageAsset = None,
              isArchived = false,
            )
            catalogueItemVariantRow1 = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow1.catalogueItemID,
              sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("selected-sku-1")))),
              isArchived = false,
            )
            catalogueItemVariantRow2 = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow2.catalogueItemID,
              sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("selected-sku-2")))),
              isArchived = false,
            )
            catalogueItemVariantRowUnselected = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowUnselected.catalogueItemID,
              sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("selected-sku-unselected")))),
              isArchived = false,
            )
            catalogueItemIDMissing = arbitrarySample[CatalogueItemID]

            _ = Set(
              catalogueItemRow1.catalogueItemID,
              catalogueItemRow2.catalogueItemID,
              catalogueItemRowUnselected.catalogueItemID,
            ) should not contain catalogueItemIDMissing

            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(
                List(catalogueItemRowUnselected, catalogueItemRow2, catalogueItemRow1)
              )
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRowUnselected, catalogueItemVariantRow2, catalogueItemVariantRow1)
              )
            )

            catalogueItemIDs = List(
              catalogueItemRow2.catalogueItemID,
              catalogueItemRow1.catalogueItemID,
              catalogueItemRow2.catalogueItemID,
              catalogueItemIDMissing,
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemSummaryGetResponse <- gatewayClient.catalogueItemSummaryGet[smithy.InternalServerError](
              catalogueItemIDs,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            catalogueItemRowsWithVariantRows = List(
              (
                catalogueItemRow = catalogueItemRow1,
                catalogueItemVariantRows = List(catalogueItemVariantRow1),
              ),
              (
                catalogueItemRow = catalogueItemRow2,
                catalogueItemVariantRows = List(catalogueItemVariantRow2),
              ),
            )
            catalogueItemSummariesExpected = catalogueItemRowsWithVariantRows.map {
              case (catalogueItemRow, catalogueItemVariantRows) =>
                smithy.CatalogueItemSummary(
                  catalogueItemID = catalogueItemRow.catalogueItemID.value,
                  name = catalogueItemRow.name.value,
                  status = catalogueItemRow.status.transformInto[smithy.CatalogueItemStatus],
                  imageNormalizedUrl = None,
                  variants = catalogueItemVariantRows.map(catalogueItemVariantRow =>
                    smithy.CatalogueItemVariantSummary(
                      catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID.value,
                      sku = catalogueItemVariantRow.sku.map(_.value),
                      label = catalogueItemVariantRow.label.map(_.value),
                      price = catalogueItemVariantRow.price.map(catalogueItemVariantPrice =>
                        smithy.CatalogueItemVariantPrice(
                          amount = catalogueItemVariantPrice.value.amount.value,
                          currency = catalogueItemVariantPrice.value.currency.transformInto[smithy.Currency],
                        )
                      ),
                      sellingUnit = smithy.CatalogueItemVariantSaleUnit(
                        quantity = smithy.CatalogueItemVariantQuantity(
                          value = catalogueItemVariantRow.sellingUnit.quantity.value.value,
                          unit = catalogueItemVariantRow.sellingUnit.quantity.unit
                            .transformInto[smithy.CatalogueItemVariantUnit],
                        ),
                        perUnit = catalogueItemVariantRow.sellingUnit.perUnit.map(catalogueItemVariantPerUnit =>
                          smithy.CatalogueItemVariantPerUnit(
                            value = catalogueItemVariantPerUnit.value.value,
                            unit = catalogueItemVariantPerUnit.unit
                              .transformInto[smithy.CatalogueItemVariantUnitPerUnit],
                          )
                        ),
                        unitSize = catalogueItemVariantRow.sellingUnit.unitSize.map(catalogueItemVariantUnitSize =>
                          smithy.CatalogueItemVariantUnitSize(
                            value = catalogueItemVariantUnitSize.value.value,
                            unit = catalogueItemVariantUnitSize.unit
                              .transformInto[smithy.CatalogueItemVariantUnitUnitSize],
                          )
                        ),
                      ),
                      status = catalogueItemVariantRow.status.transformInto[smithy.CatalogueItemVariantStatus],
                    )
                  ),
                )
            }

            _ = catalogueItemSummaryGetResponse.code shouldBe StatusCode.Ok
            _ = catalogueItemSummaryGetResponse.body.value shouldBe
              smithy.CatalogueItemSummaryGetResponse(catalogueItemSummariesExpected)

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll.toSet shouldBe Set(
              catalogueItemRow1,
              catalogueItemRow2,
              catalogueItemRowUnselected,
            )
            _ = catalogueItemVariantRowsAll.toSet shouldBe
              Set(catalogueItemVariantRow1, catalogueItemVariantRow2, catalogueItemVariantRowUnselected)
          } yield ()
      }

      "successfully exclude archived and foreign catalogue items and archived variants" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationIDForeign  = arbitrarySample[OrganizationID]
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ = organizationIDForeign shouldNot equal(organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = CatalogueItemName.assume("filtered-item"),
            imageAsset = None,
            isArchived = false,
          )
          catalogueItemRowArchived = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = CatalogueItemName.assume("filtered-item-archived"),
            imageAsset = None,
            isArchived = true,
          )
          catalogueItemRowForeign = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationIDForeign,
            name = CatalogueItemName.assume("filtered-item-foreign"),
            imageAsset = None,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("filtered-sku")))),
            isArchived = false,
          )
          catalogueItemVariantRowArchived = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("filtered-sku-archived")))),
            isArchived = true,
          )
          catalogueItemVariantRowForArchivedItem = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRowArchived.catalogueItemID,
            sku =
              arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("filtered-sku-parent-archived")))),
            isArchived = true,
          )
          catalogueItemVariantRowForeign = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationIDForeign,
            catalogueItemID = catalogueItemRowForeign.catalogueItemID,
            sku = arbitrarySample(Gen.option(Gen.const(CatalogueItemVariantSku.assume("filtered-sku-foreign")))),
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemRows(
              List(catalogueItemRowForeign, catalogueItemRowArchived, catalogueItemRow)
            )
          )
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(
                catalogueItemVariantRowForeign,
                catalogueItemVariantRowForArchivedItem,
                catalogueItemVariantRowArchived,
                catalogueItemVariantRow,
              )
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemSummaryGetResponse <- gatewayClient.catalogueItemSummaryGet[smithy.InternalServerError](
            Nil,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemSummaryGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemSummaryGetResponse.body.value shouldBe smithy.CatalogueItemSummaryGetResponse(
            List(
              smithy.CatalogueItemSummary(
                catalogueItemID = catalogueItemRow.catalogueItemID.value,
                name = catalogueItemRow.name.value,
                status = catalogueItemRow.status.transformInto[smithy.CatalogueItemStatus],
                imageNormalizedUrl = None,
                variants = List(
                  smithy.CatalogueItemVariantSummary(
                    catalogueItemVariantID = catalogueItemVariantRow.catalogueItemVariantID.value,
                    sku = catalogueItemVariantRow.sku.map(_.value),
                    label = catalogueItemVariantRow.label.map(_.value),
                    price = catalogueItemVariantRow.price.map(catalogueItemVariantPrice =>
                      smithy.CatalogueItemVariantPrice(
                        amount = catalogueItemVariantPrice.value.amount.value,
                        currency = catalogueItemVariantPrice.value.currency.transformInto[smithy.Currency],
                      )
                    ),
                    sellingUnit = smithy.CatalogueItemVariantSaleUnit(
                      quantity = smithy.CatalogueItemVariantQuantity(
                        value = catalogueItemVariantRow.sellingUnit.quantity.value.value,
                        unit = catalogueItemVariantRow.sellingUnit.quantity.unit
                          .transformInto[smithy.CatalogueItemVariantUnit],
                      ),
                      perUnit = catalogueItemVariantRow.sellingUnit.perUnit.map(catalogueItemVariantPerUnit =>
                        smithy.CatalogueItemVariantPerUnit(
                          value = catalogueItemVariantPerUnit.value.value,
                          unit = catalogueItemVariantPerUnit.unit.transformInto[smithy.CatalogueItemVariantUnitPerUnit],
                        )
                      ),
                      unitSize = catalogueItemVariantRow.sellingUnit.unitSize.map(catalogueItemVariantUnitSize =>
                        smithy.CatalogueItemVariantUnitSize(
                          value = catalogueItemVariantUnitSize.value.value,
                          unit = catalogueItemVariantUnitSize.unit
                            .transformInto[smithy.CatalogueItemVariantUnitUnitSize],
                        )
                      ),
                    ),
                    status = catalogueItemVariantRow.status.transformInto[smithy.CatalogueItemVariantStatus],
                  )
                ),
              )
            )
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll.toSet shouldBe Set(
            catalogueItemRow,
            catalogueItemRowArchived,
            catalogueItemRowForeign,
          )
          _ = catalogueItemVariantRowsAll.toSet shouldBe Set(
            catalogueItemVariantRow,
            catalogueItemVariantRowArchived,
            catalogueItemVariantRowForArchivedItem,
            catalogueItemVariantRowForeign,
          )
        } yield ()
      }
    }

    "GET /catalogue/item/uniqueness" should {
      "successfully return both values as unique when neither is reserved" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemName       = arbitrarySample[CatalogueItemName]
          catalogueItemVariantSku = arbitrarySample[CatalogueItemVariantSku]

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
            Some(catalogueItemName.value),
            Some(catalogueItemVariantSku.value),
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
            isNameUnique = Some(true),
            isSkuUnique = Some(true),
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "successfully return both values as reserved by a non-archived catalogue item and variant" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            catalogueItemName       = arbitrarySample[CatalogueItemName]
            catalogueItemVariantSku = arbitrarySample[CatalogueItemVariantSku]
            catalogueItemRow        = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = catalogueItemName,
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(catalogueItemVariantSku),
              isArchived = false,
            )
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )
            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow)))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemUniquenessGetResponse <- gatewayClient
              .catalogueItemUniquenessGet[smithy.InternalServerError](
                Some(catalogueItemName.value),
                Some(catalogueItemVariantSku.value),
                None,
                None,
                None,
                Some(organizationUserRow.organizationID),
                Some(accessJwt.accessToken),
              )

            _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
            _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
              isNameUnique = Some(false),
              isSkuUnique = Some(false),
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
          } yield ()
      }

      "successfully return only the name result when only a reserved name is supplied" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          catalogueItemName = arbitrarySample[CatalogueItemName]
          catalogueItemRow  = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = catalogueItemName,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )
          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow)))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
            Some(catalogueItemName.value),
            None,
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
            isNameUnique = Some(false),
            isSkuUnique = None,
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "successfully return only the SKU result when only a reserved SKU is supplied" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          catalogueItemVariantSku = arbitrarySample[CatalogueItemVariantSku]
          catalogueItemRow        = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = Some(catalogueItemVariantSku),
            isArchived = false,
          )
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )
          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow)))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
            None,
            Some(catalogueItemVariantSku.value),
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
            isNameUnique = None,
            isSkuUnique = Some(false),
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "successfully return archived catalogue item and variant values as unique" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          catalogueItemName        = arbitrarySample[CatalogueItemName]
          catalogueItemVariantSku  = arbitrarySample[CatalogueItemVariantSku]
          catalogueItemRowArchived = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = catalogueItemName,
            isArchived = true,
          )
          catalogueItemVariantRowArchived = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRowArchived.catalogueItemID,
            sku = Some(catalogueItemVariantSku),
            isArchived = true,
          )
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )
          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRowArchived)))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRowArchived))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
            Some(catalogueItemName.value),
            Some(catalogueItemVariantSku.value),
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
            isNameUnique = Some(true),
            isSkuUnique = Some(true),
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRowArchived)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRowArchived)
        } yield ()
      }

      "successfully ignore another organization's item name and variant SKU when checking uniqueness" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationIDForeign   = arbitrarySample[OrganizationID]
            catalogueItemName       = arbitrarySample[CatalogueItemName]
            catalogueItemVariantSku = arbitrarySample[CatalogueItemVariantSku]
            catalogueItemRowForeign = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationIDForeign,
              name = catalogueItemName,
              isArchived = false,
            )
            catalogueItemVariantRowForeign = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationIDForeign,
              catalogueItemID = catalogueItemRowForeign.catalogueItemID,
              sku = Some(catalogueItemVariantSku),
              isArchived = false,
            )
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ = organizationIDForeign shouldNot equal(organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )
            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRowForeign)))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRowForeign))
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
              Some(catalogueItemName.value),
              Some(catalogueItemVariantSku.value),
              None,
              None,
              None,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
            _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
              isNameUnique = Some(true),
              isSkuUnique = Some(true),
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRowForeign)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRowForeign)
          } yield ()
      }

      "successfully report a SKU reserved under a different letter case as not unique" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          catalogueItemVariantSkuStored = CatalogueItemVariantSku.assume("case-sensitive-sku")
          catalogueItemVariantSkuQuery  = CatalogueItemVariantSku.assume("CASE-SENSITIVE-SKU")
          catalogueItemRow              = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            sku = Some(catalogueItemVariantSkuStored),
            isArchived = false,
          )
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )
          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow)))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
            None,
            Some(catalogueItemVariantSkuQuery.value),
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
            isNameUnique = None,
            isSkuUnique = Some(false),
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "successfully report a name reserved under a different letter case as unique" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          catalogueItemNameStored = CatalogueItemName.assume("case-sensitive-name")
          catalogueItemNameQuery  = CatalogueItemName.assume("CASE-SENSITIVE-NAME")
          catalogueItemRow        = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = catalogueItemNameStored,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )
          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow)))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
            Some(catalogueItemNameQuery.value),
            None,
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
            isNameUnique = Some(true),
            isSkuUnique = None,
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "successfully report a name and SKU used by another item and variant as not unique when the edited item and variant are excluded" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            catalogueItemName             = CatalogueItemName.assume("name-taken")
            catalogueItemNameEdited       = CatalogueItemName.assume("name-edited")
            catalogueItemVariantSku       = CatalogueItemVariantSku.assume("sku-taken")
            catalogueItemVariantSkuEdited = CatalogueItemVariantSku.assume("sku-edited")
            catalogueItemRow              = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = catalogueItemName,
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              sku = Some(catalogueItemVariantSku),
              isArchived = false,
            )
            catalogueItemRowEdited = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = catalogueItemNameEdited,
              isArchived = false,
            )
            catalogueItemVariantRowEdited = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowEdited.catalogueItemID,
              sku = Some(catalogueItemVariantSkuEdited),
              isArchived = false,
            )
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow, catalogueItemRowEdited))
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowEdited)
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
              Some(catalogueItemName.value),
              Some(catalogueItemVariantSku.value),
              None,
              Some(catalogueItemRowEdited.catalogueItemID),
              Some(catalogueItemVariantRowEdited.catalogueItemVariantID),
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
            _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
              isNameUnique = Some(false),
              isSkuUnique = Some(false),
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll should contain theSameElementsAs List(catalogueItemRow, catalogueItemRowEdited)
            _ = catalogueItemVariantRowsAll should contain theSameElementsAs List(
              catalogueItemVariantRow,
              catalogueItemVariantRowEdited,
            )
          } yield ()
      }

      "successfully report a label held by another non-archived variant of the item as not unique" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item"),
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              label = Some(CatalogueItemVariantLabel.assume("500 ml")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow)))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
              None,
              None,
              Some("500 ml"),
              Some(catalogueItemRow.catalogueItemID),
              None,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
            _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
              isNameUnique = None,
              isSkuUnique = None,
              isLabelUnique = Some(false),
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
          } yield ()
      }

      "successfully report a label held only by an archived variant of the item or a variant of another item as unique" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item"),
              isArchived = false,
            )
            catalogueItemRowOther = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              name = CatalogueItemName.assume("item-other"),
              isArchived = false,
            )
            catalogueItemVariantRowArchived = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              label = Some(CatalogueItemVariantLabel.assume("500 ml")),
              isArchived = true,
            )
            catalogueItemVariantRowOther = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRowOther.catalogueItemID,
              label = Some(CatalogueItemVariantLabel.assume("500 ml")),
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow, catalogueItemRowOther))
            )
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRowArchived, catalogueItemVariantRowOther)
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
              None,
              None,
              Some("500 ml"),
              Some(catalogueItemRow.catalogueItemID),
              None,
              Some(organizationUserRow.organizationID),
              Some(accessJwt.accessToken),
            )

            _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
            _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
              isNameUnique = None,
              isSkuUnique = None,
              isLabelUnique = Some(true),
            )

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll should contain theSameElementsAs List(catalogueItemRow, catalogueItemRowOther)
            _ = catalogueItemVariantRowsAll should contain theSameElementsAs List(
              catalogueItemVariantRowArchived,
              catalogueItemVariantRowOther,
            )
          } yield ()
      }

      "successfully report a variant's own label as unique when that variant is excluded" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationUserRow.organizationID,
            name = CatalogueItemName.assume("item"),
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationUserRow.organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            label = Some(CatalogueItemVariantLabel.assume("500 ml")),
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRows(List(catalogueItemRow)))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(List(catalogueItemVariantRow))
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
            None,
            None,
            Some("500 ml"),
            Some(catalogueItemRow.catalogueItemID),
            Some(catalogueItemVariantRow.catalogueItemVariantID),
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.Ok
          _ = catalogueItemUniquenessGetResponse.body.value shouldBe smithy.CatalogueItemUniquenessGetResponse(
            isNameUnique = None,
            isSkuUnique = None,
            isLabelUnique = Some(true),
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll shouldBe List(catalogueItemVariantRow)
        } yield ()
      }

      "fail with a ValidationError when none of name, SKU and label is supplied" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.ValidationError](
            None,
            None,
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemUniquenessGetResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(
              smithy.InvalidField(path = "/name"),
              smithy.InvalidField(path = "/sku"),
              smithy.InvalidField(path = "/label"),
            )
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "fail with a ValidationError when the supplied name and SKU are invalid" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          catalogueItemNameInvalid       = ""
          catalogueItemVariantSkuInvalid = ""

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.ValidationError](
            Some(catalogueItemNameInvalid),
            Some(catalogueItemVariantSkuInvalid),
            None,
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemUniquenessGetResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/name"), smithy.InvalidField(path = "/sku"))
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }

      "fail with a ValidationError naming the item ID when a label is supplied without it" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)
          organizationUserRole <- Random.shuffle(OrganizationUserRole.userRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationUserRow.organizationID)

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          catalogueItemUniquenessGetResponse <- gatewayClient.catalogueItemUniquenessGet[smithy.ValidationError](
            None,
            None,
            Some("500 ml"),
            None,
            None,
            Some(organizationUserRow.organizationID),
            Some(accessJwt.accessToken),
          )

          _ = catalogueItemUniquenessGetResponse.code shouldBe StatusCode.BadRequest
          _ = catalogueItemUniquenessGetResponse.body.left.value shouldBe smithy.ValidationError(
            invalidFields = List(smithy.InvalidField(path = "/catalogueItemID"))
          )

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe Nil
          _ = catalogueItemVariantRowsAll shouldBe Nil
        } yield ()
      }
    }

    "middleware" should {
      "fail with a BadRequest when the organization id header is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          organizationID   = arbitrarySample[OrganizationID]
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )
          catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
            )
          )

          catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
          catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
          catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
          catalogueItemName             = arbitrarySample[CatalogueItemName]

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.catalogueItemPost[smithy.BadRequest](
                catalogueItemPostRequest,
                None,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemBatchPost[smithy.BadRequest](
                catalogueItemBatchPostRequest,
                None,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemPut[smithy.BadRequest](
                catalogueItemPutRequest,
                catalogueItemRow.catalogueItemID,
                None,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemArchivePut[smithy.BadRequest](
                catalogueItemRow.catalogueItemID,
                None,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemVariantArchivePut[smithy.BadRequest](
                catalogueItemRow.catalogueItemID,
                catalogueItemVariantRow.catalogueItemVariantID,
                None,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemGet[smithy.BadRequest](
                catalogueItemRow.catalogueItemID,
                None,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemSummaryGet[smithy.BadRequest](
                Nil,
                None,
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemUniquenessGet[smithy.BadRequest](
                Some(catalogueItemName.value),
                None,
                None,
                None,
                None,
                None,
                Some(accessJwt.accessToken),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.BadRequest)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.BadRequest()))

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
        } yield ()
      }

      "fail with an Unauthorized when the access token is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationID   = arbitrarySample[OrganizationID]
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )
          catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
            )
          )

          catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
          catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
          catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
          catalogueItemName             = arbitrarySample[CatalogueItemName]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.catalogueItemPost[smithy.Unauthorized](
                catalogueItemPostRequest,
                Some(organizationID),
                None,
              ),
              gatewayClient.catalogueItemBatchPost[smithy.Unauthorized](
                catalogueItemBatchPostRequest,
                Some(organizationID),
                None,
              ),
              gatewayClient.catalogueItemPut[smithy.Unauthorized](
                catalogueItemPutRequest,
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                None,
              ),
              gatewayClient.catalogueItemArchivePut[smithy.Unauthorized](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                None,
              ),
              gatewayClient.catalogueItemVariantArchivePut[smithy.Unauthorized](
                catalogueItemRow.catalogueItemID,
                catalogueItemVariantRow.catalogueItemVariantID,
                Some(organizationID),
                None,
              ),
              gatewayClient.catalogueItemGet[smithy.Unauthorized](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                None,
              ),
              gatewayClient.catalogueItemSummaryGet[smithy.Unauthorized](
                Nil,
                Some(organizationID),
                None,
              ),
              gatewayClient.catalogueItemUniquenessGet[smithy.Unauthorized](
                Some(catalogueItemName.value),
                None,
                None,
                None,
                None,
                Some(organizationID),
                None,
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
        } yield ()
      }

      "fail with an Unauthorized when the access token is invalid on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationID   = arbitrarySample[OrganizationID]
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )
          catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
            )
          )

          catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
          catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
          catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
          catalogueItemName             = arbitrarySample[CatalogueItemName]

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.catalogueItemPost[smithy.Unauthorized](
                catalogueItemPostRequest,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.catalogueItemBatchPost[smithy.Unauthorized](
                catalogueItemBatchPostRequest,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.catalogueItemPut[smithy.Unauthorized](
                catalogueItemPutRequest,
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.catalogueItemArchivePut[smithy.Unauthorized](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.catalogueItemVariantArchivePut[smithy.Unauthorized](
                catalogueItemRow.catalogueItemID,
                catalogueItemVariantRow.catalogueItemVariantID,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.catalogueItemGet[smithy.Unauthorized](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.catalogueItemSummaryGet[smithy.Unauthorized](
                Nil,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
              gatewayClient.catalogueItemUniquenessGet[smithy.Unauthorized](
                Some(catalogueItemName.value),
                None,
                None,
                None,
                None,
                Some(organizationID),
                Some(AccessToken("invalidtoken")),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Unauthorized()))

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
        } yield ()
      }

      "fail with a Forbidden when the user is not in a completed onboard stage on every endpoint" in withContext {
        context =>
          import context.*

          for {
            onboardStageInvalid <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.completedStages)
              .map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStageInvalid)
            organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRole)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )
            catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
              )
            )

            catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
            catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
            catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
            catalogueItemName             = arbitrarySample[CatalogueItemName]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.catalogueItemPost[smithy.Forbidden](
                  catalogueItemPostRequest,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemBatchPost[smithy.Forbidden](
                  catalogueItemBatchPostRequest,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemPut[smithy.Forbidden](
                  catalogueItemPutRequest,
                  catalogueItemRow.catalogueItemID,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemArchivePut[smithy.Forbidden](
                  catalogueItemRow.catalogueItemID,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemVariantArchivePut[smithy.Forbidden](
                  catalogueItemRow.catalogueItemID,
                  catalogueItemVariantRow.catalogueItemVariantID,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemGet[smithy.Forbidden](
                  catalogueItemRow.catalogueItemID,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemSummaryGet[smithy.Forbidden](
                  Nil,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemUniquenessGet[smithy.Forbidden](
                  Some(catalogueItemName.value),
                  None,
                  None,
                  None,
                  None,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Forbidden()))

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
          } yield ()
      }

      "fail with a Forbidden when the organization user role is not allowed on every write endpoint" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)
            organizationUserRoleInvalid <- Random
              .shuffle(OrganizationUserRole.values.toList diff OrganizationUserRole.adminRoles)
              .map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow]
              .copy(userID = userDetailsRow.userID, userRole = organizationUserRoleInvalid)
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(organizationID = organizationUserRow.organizationID)

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationUserRow.organizationID,
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )
            catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationUserRow.organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
              )
            )

            catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
            catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
            catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.catalogueItemPost[smithy.Forbidden](
                  catalogueItemPostRequest,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemBatchPost[smithy.Forbidden](
                  catalogueItemBatchPostRequest,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemPut[smithy.Forbidden](
                  catalogueItemPutRequest,
                  catalogueItemRow.catalogueItemID,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemArchivePut[smithy.Forbidden](
                  catalogueItemRow.catalogueItemID,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemVariantArchivePut[smithy.Forbidden](
                  catalogueItemRow.catalogueItemID,
                  catalogueItemVariantRow.catalogueItemVariantID,
                  Some(organizationUserRow.organizationID),
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(5)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(5)(Some(smithy.Forbidden()))

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
          } yield ()
      }

      "fail with an InternalServerError when the user details do not exist on every endpoint" in withContext {
        context =>
          import context.*

          for {
            userID           = arbitrarySample[UserID]
            organizationID   = arbitrarySample[OrganizationID]
            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationID,
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )
            catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
              )
            )

            catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
            catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
            catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
            catalogueItemName             = arbitrarySample[CatalogueItemName]

            accessJwt <- jwtService.generateAccessToken(userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.catalogueItemPost[smithy.InternalServerError](
                  catalogueItemPostRequest,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemBatchPost[smithy.InternalServerError](
                  catalogueItemBatchPostRequest,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemPut[smithy.InternalServerError](
                  catalogueItemPutRequest,
                  catalogueItemRow.catalogueItemID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemArchivePut[smithy.InternalServerError](
                  catalogueItemRow.catalogueItemID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemVariantArchivePut[smithy.InternalServerError](
                  catalogueItemRow.catalogueItemID,
                  catalogueItemVariantRow.catalogueItemVariantID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemGet[smithy.InternalServerError](
                  catalogueItemRow.catalogueItemID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemSummaryGet[smithy.InternalServerError](
                  Nil,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
                  Some(catalogueItemName.value),
                  None,
                  None,
                  None,
                  None,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.InternalServerError()))

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
          } yield ()
      }

      "fail with an InternalServerError when the user is archived on every endpoint" in withContext { context =>
        import context.*

        for {
          userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(
            onboardStage = OnboardStage.PhoneVerified,
            isArchived = true,
          )
          userID           = userDetailsRowArchived.userID
          organizationID   = arbitrarySample[OrganizationID]
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )
          catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
            )
          )

          catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
          catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
          catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
          catalogueItemName             = arbitrarySample[CatalogueItemName]

          organizationUserRole <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationID, isArchived = false)
          organizationUserRow = arbitrarySample[OrganizationUserRow]
            .copy(organizationID = organizationID, userID = userID, userRole = organizationUserRole)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowArchived))
          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            } yield ()
          )

          accessJwt <- jwtService.generateAccessToken(userID)

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.catalogueItemPost[smithy.InternalServerError](
                catalogueItemPostRequest,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemBatchPost[smithy.InternalServerError](
                catalogueItemBatchPostRequest,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemPut[smithy.InternalServerError](
                catalogueItemPutRequest,
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemArchivePut[smithy.InternalServerError](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemVariantArchivePut[smithy.InternalServerError](
                catalogueItemRow.catalogueItemID,
                catalogueItemVariantRow.catalogueItemVariantID,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemGet[smithy.InternalServerError](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemSummaryGet[smithy.InternalServerError](
                Nil,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
              gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
                Some(catalogueItemName.value),
                None,
                None,
                None,
                None,
                Some(organizationID),
                Some(accessJwt.accessToken),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.InternalServerError)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.InternalServerError()))

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
        } yield ()
      }

      "fail with an InternalServerError when the user does not belong to the organization on every endpoint" in withContext {
        context =>
          import context.*

          for {
            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow]
              .copy(onboardStage = onboardStage)

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

            organizationID   = arbitrarySample[OrganizationID]
            catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
              organizationID = organizationID,
              isArchived = false,
            )
            catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )
            catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
              organizationID = organizationID,
              catalogueItemID = catalogueItemRow.catalogueItemID,
              isArchived = false,
            )

            _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
            _ <- postgresClient.executeQuery(
              catalogueQueries.insertCatalogueItemVariantRows(
                List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
              )
            )

            catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
            catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
            catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
            catalogueItemName             = arbitrarySample[CatalogueItemName]

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.catalogueItemPost[smithy.InternalServerError](
                  catalogueItemPostRequest,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemBatchPost[smithy.InternalServerError](
                  catalogueItemBatchPostRequest,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemPut[smithy.InternalServerError](
                  catalogueItemPutRequest,
                  catalogueItemRow.catalogueItemID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemArchivePut[smithy.InternalServerError](
                  catalogueItemRow.catalogueItemID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemVariantArchivePut[smithy.InternalServerError](
                  catalogueItemRow.catalogueItemID,
                  catalogueItemVariantRow.catalogueItemVariantID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemGet[smithy.InternalServerError](
                  catalogueItemRow.catalogueItemID,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemSummaryGet[smithy.InternalServerError](
                  Nil,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
                gatewayClient.catalogueItemUniquenessGet[smithy.InternalServerError](
                  Some(catalogueItemName.value),
                  None,
                  None,
                  None,
                  None,
                  Some(organizationID),
                  Some(accessJwt.accessToken),
                ),
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.InternalServerError()))

            catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
            catalogueItemVariantRowsAll <- postgresClient.executeQuery(
              catalogueQueries.getAllCatalogueItemVariantRowsTesting
            )

            _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
            _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
          } yield ()
      }

      "fail with a Forbidden when the organization is archived on every endpoint" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRowOwner = arbitrarySample[UserDetailsRow]
            .copy(onboardStage = onboardStage)

          organizationID   = arbitrarySample[OrganizationID]
          catalogueItemRow = arbitrarySample[CatalogueItemRow].copy(
            organizationID = organizationID,
            isArchived = false,
          )
          catalogueItemVariantRow = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )
          catalogueItemVariantRowSibling = arbitrarySample[CatalogueItemVariantRow].copy(
            organizationID = organizationID,
            catalogueItemID = catalogueItemRow.catalogueItemID,
            isArchived = false,
          )

          _ <- postgresClient.executeQuery(catalogueQueries.insertCatalogueItemRow(catalogueItemRow))
          _ <- postgresClient.executeQuery(
            catalogueQueries.insertCatalogueItemVariantRows(
              List(catalogueItemVariantRow, catalogueItemVariantRowSibling)
            )
          )

          catalogueItemPostRequest      = arbitrarySample[smithy.CatalogueItemPostRequest]
          catalogueItemBatchPostRequest = arbitrarySample[smithy.CatalogueItemBatchPostRequest]
          catalogueItemPutRequest       = arbitrarySample[smithy.CatalogueItemPutRequest]
          catalogueItemName             = arbitrarySample[CatalogueItemName]

          userDetailsRowUser             = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)
          organizationDetailsRowArchived = arbitrarySample[OrganizationDetailsRow]
            .copy(organizationID = organizationID, isArchived = true)
          organizationUserRowOwner = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowOwner.userID,
              userRole = OrganizationUserRole.Owner,
            )
          organizationUserRowUser = arbitrarySample[OrganizationUserRow]
            .copy(
              organizationID = organizationID,
              userID = userDetailsRowUser.userID,
              userRole = OrganizationUserRole.User,
            )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              List(userDetailsRowOwner, userDetailsRowUser),
              organizationDetailsRowArchived,
              List(organizationUserRowOwner, organizationUserRowUser),
            )
          )

          accessJwtOwner <- jwtService.generateAccessToken(userDetailsRowOwner.userID)
          accessJwtUser  <- jwtService.generateAccessToken(userDetailsRowUser.userID)

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.catalogueItemPost[smithy.Forbidden](
                catalogueItemPostRequest,
                Some(organizationID),
                Some(accessJwtOwner.accessToken),
              ),
              gatewayClient.catalogueItemBatchPost[smithy.Forbidden](
                catalogueItemBatchPostRequest,
                Some(organizationID),
                Some(accessJwtOwner.accessToken),
              ),
              gatewayClient.catalogueItemPut[smithy.Forbidden](
                catalogueItemPutRequest,
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(accessJwtOwner.accessToken),
              ),
              gatewayClient.catalogueItemArchivePut[smithy.Forbidden](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(accessJwtOwner.accessToken),
              ),
              gatewayClient.catalogueItemVariantArchivePut[smithy.Forbidden](
                catalogueItemRow.catalogueItemID,
                catalogueItemVariantRow.catalogueItemVariantID,
                Some(organizationID),
                Some(accessJwtOwner.accessToken),
              ),
              gatewayClient.catalogueItemGet[smithy.Forbidden](
                catalogueItemRow.catalogueItemID,
                Some(organizationID),
                Some(accessJwtUser.accessToken),
              ),
              gatewayClient.catalogueItemSummaryGet[smithy.Forbidden](
                Nil,
                Some(organizationID),
                Some(accessJwtUser.accessToken),
              ),
              gatewayClient.catalogueItemUniquenessGet[smithy.Forbidden](
                Some(catalogueItemName.value),
                None,
                None,
                None,
                None,
                Some(organizationID),
                Some(accessJwtUser.accessToken),
              ),
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(8)(StatusCode.Forbidden)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(8)(Some(smithy.Forbidden()))

          catalogueItemRowsAll        <- postgresClient.executeQuery(catalogueQueries.getAllCatalogueItemRowsTesting)
          catalogueItemVariantRowsAll <- postgresClient.executeQuery(
            catalogueQueries.getAllCatalogueItemVariantRowsTesting
          )

          _ = catalogueItemRowsAll shouldBe List(catalogueItemRow)
          _ = catalogueItemVariantRowsAll.toSet shouldBe Set(catalogueItemVariantRow, catalogueItemVariantRowSibling)
        } yield ()
      }
    }
  }
}
