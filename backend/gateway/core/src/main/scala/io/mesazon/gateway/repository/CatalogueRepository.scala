package io.mesazon.gateway.repository

import cats.data.NonEmptyList
import io.github.gaelrenoux.tranzactio.DatabaseOps
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.CatalogueRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.CatalogueQueries
import io.mesazon.generator.IDGenerator
import org.typelevel.doobie.Transactor
import zio.*

import java.time.Instant

trait CatalogueRepository {

  def insertCatalogueItem(
      organizationID: OrganizationID,
      catalogueItemInsertInput: CatalogueItemInsertInput,
  ): IO[ServiceError, CatalogueItemID]

  def insertCatalogueItems(
      organizationID: OrganizationID,
      catalogueItemInsertInputs: NonEmptyChunk[CatalogueItemInsertInput],
  ): IO[ServiceError, NonEmptyChunk[CatalogueItemID]]

  def updateCatalogueItem(
      organizationID: OrganizationID,
      catalogueItemID: CatalogueItemID,
      nameOptUpdate: Option[CatalogueItemName] = None,
      descriptionOptUpdate: Option[Option[CatalogueItemDescription]] = None,
      imageAssetOptUpdate: Option[CatalogueItemImageAsset] = None,
      statusOptUpdate: Option[CatalogueItemStatus] = None,
      catalogueItemVariantUpdateInputs: List[CatalogueItemVariantUpdateInput],
      catalogueItemVariantInsertInputs: List[CatalogueItemVariantInsertInput],
  ): IO[ServiceError, Unit]

  def archiveCatalogueItem(
      organizationID: OrganizationID,
      catalogueItemID: CatalogueItemID,
  ): IO[ServiceError, Unit]

  def archiveCatalogueItemVariant(
      organizationID: OrganizationID,
      catalogueItemID: CatalogueItemID,
      catalogueItemVariantID: CatalogueItemVariantID,
  ): IO[ServiceError, Unit]

  def getCatalogueItemWithVariants(
      organizationID: OrganizationID,
      catalogueItemID: CatalogueItemID,
  ): IO[ServiceError, Option[CatalogueItemWithVariantsRow]]

  def getAllCatalogueItemSummaries(
      organizationID: OrganizationID
  ): IO[ServiceError, List[CatalogueItemSummaryRow]]

  def getCatalogueItemSummaries(
      organizationID: OrganizationID,
      catalogueItemIDs: NonEmptyChunk[CatalogueItemID],
  ): IO[ServiceError, List[CatalogueItemSummaryRow]]

  def isUniqueCatalogueItemName(
      organizationID: OrganizationID,
      name: CatalogueItemName,
      catalogueItemIDOpt: Option[CatalogueItemID],
  ): IO[ServiceError, Boolean]

  def isUniqueCatalogueItemVariantSKU(
      organizationID: OrganizationID,
      sku: CatalogueItemVariantSku,
      catalogueItemVariantIDOpt: Option[CatalogueItemVariantID],
  ): IO[ServiceError, Boolean]

  def isUniqueCatalogueItemVariantLabel(
      organizationID: OrganizationID,
      catalogueItemID: CatalogueItemID,
      label: CatalogueItemVariantLabel,
      catalogueItemVariantIDOpt: Option[CatalogueItemVariantID],
  ): IO[ServiceError, Boolean]
}

object CatalogueRepository {

  case class CatalogueItemInsertInput(
      name: CatalogueItemName,
      description: Option[CatalogueItemDescription],
      variants: NonEmptyChunk[CatalogueItemVariantInsertInput],
  )

  case class CatalogueItemVariantInsertInput(
      sku: Option[CatalogueItemVariantSku],
      label: Option[CatalogueItemVariantLabel],
      description: Option[CatalogueItemVariantDescription],
      attributes: Map[CatalogueItemVariantAttributeName, CatalogueItemVariantAttributeValue],
      price: Option[CatalogueItemVariantPrice],
      sellingUnit: CatalogueItemVariantSaleUnit,
      status: CatalogueItemVariantStatus,
  )

  case class CatalogueItemVariantUpdateInput(
      catalogueItemVariantID: CatalogueItemVariantID,
      sku: Option[Option[CatalogueItemVariantSku]],
      label: Option[Option[CatalogueItemVariantLabel]],
      description: Option[Option[CatalogueItemVariantDescription]],
      attributes: Option[Map[CatalogueItemVariantAttributeName, CatalogueItemVariantAttributeValue]],
      price: Option[Option[CatalogueItemVariantPrice]],
      sellingUnit: Option[CatalogueItemVariantSaleUnit],
      status: Option[CatalogueItemVariantStatus],
  )

  private final class CatalogueRepositoryImpl(
      database: DatabaseOps.ServiceOps[Transactor[Task]],
      catalogueQueries: CatalogueQueries,
      timeProvider: TimeProvider,
      idGenerator: IDGenerator,
  ) extends CatalogueRepository {

    override def insertCatalogueItem(
        organizationID: OrganizationID,
        catalogueItemInsertInput: CatalogueItemInsertInput,
    ): IO[ServiceError, CatalogueItemID] = for {
      instantNow                        <- timeProvider.instantNow
      catalogueItemID                   <- generateCatalogueItemID
      catalogueItemVariantIDsWithInputs <- ZIO.foreach(catalogueItemInsertInput.variants)(
        catalogueItemVariantInsertInput =>
          generateCatalogueItemVariantID.map(catalogueItemVariantID =>
            (
              catalogueItemVariantID = catalogueItemVariantID,
              catalogueItemVariantInsertInput = catalogueItemVariantInsertInput,
            )
          )
      )
      catalogueItemRow = buildCatalogueItemRow(
        organizationID,
        catalogueItemID,
        catalogueItemInsertInput,
        instantNow,
      )
      catalogueItemVariantRows = catalogueItemVariantIDsWithInputs.map(catalogueItemVariantIDWithInput =>
        buildCatalogueItemVariantRow(
          organizationID,
          catalogueItemID,
          catalogueItemVariantIDWithInput.catalogueItemVariantID,
          catalogueItemVariantIDWithInput.catalogueItemVariantInsertInput,
          instantNow,
        )
      )
      _ <- database
        .transactionOrWiden(for {
          _ <- catalogueQueries.insertCatalogueItemRow(catalogueItemRow)
          _ <- catalogueQueries.insertCatalogueItemVariantRows(catalogueItemVariantRows.toList)
        } yield ())
        .mapError(
          catchUniqueConstraintViolation(
            s"Failed to insert catalogue item with ID: [$catalogueItemID]",
            uniqueConstraintViolationMessage,
          )
        )
    } yield catalogueItemID

    override def insertCatalogueItems(
        organizationID: OrganizationID,
        catalogueItemInsertInputs: NonEmptyChunk[CatalogueItemInsertInput],
    ): IO[ServiceError, NonEmptyChunk[CatalogueItemID]] = for {
      instantNow                 <- timeProvider.instantNow
      catalogueItemIDsWithInputs <- ZIO.foreach(catalogueItemInsertInputs)(catalogueItemInsertInput =>
        generateCatalogueItemID.map(catalogueItemID =>
          (catalogueItemID = catalogueItemID, catalogueItemInsertInput = catalogueItemInsertInput)
        )
      )
      catalogueItemRowsWithVariantRows <- ZIO.foreach(catalogueItemIDsWithInputs) { catalogueItemIDWithInput =>
        ZIO
          .foreach(catalogueItemIDWithInput.catalogueItemInsertInput.variants)(catalogueItemVariantInsertInput =>
            generateCatalogueItemVariantID.map(catalogueItemVariantID =>
              (
                catalogueItemVariantID = catalogueItemVariantID,
                catalogueItemVariantInsertInput = catalogueItemVariantInsertInput,
              )
            )
          )
          .map(catalogueItemVariantIDsWithInputs =>
            (
              catalogueItemRow = buildCatalogueItemRow(
                organizationID,
                catalogueItemIDWithInput.catalogueItemID,
                catalogueItemIDWithInput.catalogueItemInsertInput,
                instantNow,
              ),
              catalogueItemVariantRows = catalogueItemVariantIDsWithInputs.map(catalogueItemVariantIDWithInput =>
                buildCatalogueItemVariantRow(
                  organizationID,
                  catalogueItemIDWithInput.catalogueItemID,
                  catalogueItemVariantIDWithInput.catalogueItemVariantID,
                  catalogueItemVariantIDWithInput.catalogueItemVariantInsertInput,
                  instantNow,
                )
              ),
            )
          )
      }
      catalogueItemRows        = catalogueItemRowsWithVariantRows.map(_.catalogueItemRow)
      catalogueItemVariantRows = catalogueItemRowsWithVariantRows.flatMap(_.catalogueItemVariantRows)
      _ <- database
        .transactionOrWiden(for {
          _ <- catalogueQueries.insertCatalogueItemRows(catalogueItemRows.toList)
          _ <- catalogueQueries.insertCatalogueItemVariantRows(catalogueItemVariantRows.toList)
        } yield ())
        .mapError(
          catchUniqueConstraintViolation(
            s"Failed to insert catalogue items for organization ID: [$organizationID]",
            uniqueConstraintViolationMessage,
          )
        )
    } yield catalogueItemIDsWithInputs.map(_.catalogueItemID)

    override def updateCatalogueItem(
        organizationID: OrganizationID,
        catalogueItemID: CatalogueItemID,
        nameOptUpdate: Option[CatalogueItemName],
        descriptionOptUpdate: Option[Option[CatalogueItemDescription]],
        imageAssetOptUpdate: Option[CatalogueItemImageAsset],
        statusOptUpdate: Option[CatalogueItemStatus],
        catalogueItemVariantUpdateInputs: List[CatalogueItemVariantUpdateInput],
        catalogueItemVariantInsertInputs: List[CatalogueItemVariantInsertInput],
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      updatedAt = UpdatedAt(instantNow)
      catalogueItemVariantIDsWithInsertInputs <- ZIO.foreach(catalogueItemVariantInsertInputs)(
        catalogueItemVariantInsertInput =>
          generateCatalogueItemVariantID.map(catalogueItemVariantID =>
            (
              catalogueItemVariantID = catalogueItemVariantID,
              catalogueItemVariantInsertInput = catalogueItemVariantInsertInput,
            )
          )
      )
      _ <- database.transactionOrWiden {
        for {
          affectedItemRows <- catalogueQueries.updateCatalogueItemRow(
            organizationID,
            catalogueItemID,
            updatedAt,
            nameOptUpdate,
            descriptionOptUpdate,
            imageAssetOptUpdate,
            statusOptUpdate,
          )
          _ <-
            if (affectedItemRows == 0) ZIO.unit
            else
              for {
                catalogueItemVariantUpdateInputsOptNonEmpty = NonEmptyList.fromList(catalogueItemVariantUpdateInputs)
                catalogueItemVariantRowsOpt <- ZIO.foreach(
                  catalogueItemVariantUpdateInputsOptNonEmpty
                )(catalogueItemVariantUpdateInputsNonEmpty =>
                  catalogueQueries.getCatalogueItemVariantRowsByIDs(
                    organizationID,
                    catalogueItemID,
                    catalogueItemVariantUpdateInputsNonEmpty.map(_.catalogueItemVariantID),
                  )
                )
                _ <- catalogueItemVariantRowsOpt match {
                  case None                           => ZIO.unit
                  case Some(catalogueItemVariantRows) =>
                    if (catalogueItemVariantRows.size != catalogueItemVariantUpdateInputs.size)
                      ZIO.fail(
                        ServiceError.InternalServerError.UnexpectedError(
                          s"Failed to update catalogue item with ID: [$catalogueItemID]. Some catalogue item variant IDs do not exist, belong to another catalogue item, or are archived. Requested: [${catalogueItemVariantUpdateInputs.map(_.catalogueItemVariantID)}], Found: [${catalogueItemVariantRows}]"
                        )
                      )
                    else ZIO.unit
                }
                catalogueItemVariantRowsOptUpdated = mergeCatalogueItemVariantUpdateInputs(
                  catalogueItemVariantUpdateInputsOptNonEmpty,
                  catalogueItemVariantRowsOpt.getOrElse(Nil),
                  updatedAt,
                )
                _ <- ZIO.foreach(catalogueItemVariantRowsOptUpdated)(catalogueItemVariantRowsUpdated =>
                  catalogueQueries.updateCatalogueItemVariantRows(
                    organizationID,
                    catalogueItemID,
                    catalogueItemVariantRowsUpdated,
                  )
                )
                catalogueItemVariantRows = catalogueItemVariantIDsWithInsertInputs.map(
                  catalogueItemVariantIDWithInput =>
                    buildCatalogueItemVariantRow(
                      organizationID,
                      catalogueItemID,
                      catalogueItemVariantIDWithInput.catalogueItemVariantID,
                      catalogueItemVariantIDWithInput.catalogueItemVariantInsertInput,
                      instantNow,
                    )
                )
                _ <- catalogueQueries.insertCatalogueItemVariantRows(catalogueItemVariantRows)
              } yield ()
        } yield ()
      }.mapError {
        case s: ServiceError => s
        case throwable       =>
          catchUniqueConstraintViolation(
            s"Failed to update catalogue item with ID: [$catalogueItemID]",
            uniqueConstraintViolationMessage,
          )(throwable)
      }
    } yield ()

    override def archiveCatalogueItem(
        organizationID: OrganizationID,
        catalogueItemID: CatalogueItemID,
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      updatedAt = UpdatedAt(instantNow)
      _ <- database
        .transactionOrWiden(for {
          affectedItemRows <- catalogueQueries.archiveCatalogueItemRow(organizationID, catalogueItemID, updatedAt)
          _                <-
            if (affectedItemRows == 0) ZIO.unit
            else
              catalogueQueries.archiveCatalogueItemVariantRowsByCatalogueItemID(
                organizationID,
                catalogueItemID,
                updatedAt,
              )
        } yield ())
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to archive catalogue item with ID: [$catalogueItemID]",
            e,
          )
        )
    } yield ()

    override def archiveCatalogueItemVariant(
        organizationID: OrganizationID,
        catalogueItemID: CatalogueItemID,
        catalogueItemVariantID: CatalogueItemVariantID,
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      updatedAt = UpdatedAt(instantNow)
      _ <- database.transactionOrWiden {
        for {
          isCatalogueItemRowLocked <- catalogueQueries.lockCatalogueItemRow(organizationID, catalogueItemID)
          _                        <-
            if (!isCatalogueItemRowLocked) ZIO.unit
            else
              for {
                catalogueItemVariantIDs <- catalogueQueries.getCatalogueItemVariantIDs(
                  organizationID,
                  catalogueItemID,
                )
                _ <-
                  if (!catalogueItemVariantIDs.contains(catalogueItemVariantID)) ZIO.unit
                  else if (catalogueItemVariantIDs == List(catalogueItemVariantID))
                    ZIO.fail(
                      ServiceError.ForbiddenError.InvalidAction(
                        "archiveCatalogueItemVariant",
                        s"Catalogue item variant [$catalogueItemVariantID] is the last non-archived variant of catalogue item [$catalogueItemID]; archive the catalogue item instead",
                      )
                    )
                  else
                    catalogueQueries.archiveCatalogueItemVariantRow(
                      organizationID,
                      catalogueItemID,
                      catalogueItemVariantID,
                      updatedAt,
                    )
              } yield ()
        } yield ()
      }.mapError {
        case s: ServiceError => s
        case throwable       =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to archive catalogue item variant with ID: [$catalogueItemVariantID]",
            throwable,
          )
      }
    } yield ()

    override def getCatalogueItemWithVariants(
        organizationID: OrganizationID,
        catalogueItemID: CatalogueItemID,
    ): IO[ServiceError, Option[CatalogueItemWithVariantsRow]] =
      database
        .transactionOrWiden(catalogueQueries.getCatalogueItemWithVariantsRow(organizationID, catalogueItemID))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get catalogue item with ID: [$catalogueItemID]",
            e,
          )
        )

    override def getAllCatalogueItemSummaries(
        organizationID: OrganizationID
    ): IO[ServiceError, List[CatalogueItemSummaryRow]] =
      database
        .transactionOrWiden(catalogueQueries.getAllCatalogueItemSummaryRows(organizationID))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get catalogue item summaries for organization ID: [$organizationID]",
            e,
          )
        )

    override def getCatalogueItemSummaries(
        organizationID: OrganizationID,
        catalogueItemIDs: NonEmptyChunk[CatalogueItemID],
    ): IO[ServiceError, List[CatalogueItemSummaryRow]] =
      database
        .transactionOrWiden(
          catalogueQueries.getCatalogueItemSummaryRowsByIDs(organizationID, catalogueItemIDs)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get catalogue item summaries for organization ID: [$organizationID], catalogue item IDs: [${catalogueItemIDs.mkString(", ")}]",
            e,
          )
        )

    override def isUniqueCatalogueItemName(
        organizationID: OrganizationID,
        name: CatalogueItemName,
        catalogueItemIDOpt: Option[CatalogueItemID],
    ): IO[ServiceError, Boolean] =
      database
        .transactionOrWiden(catalogueQueries.isUniqueCatalogueItemName(organizationID, name, catalogueItemIDOpt))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to check name uniqueness for organizationID: [$organizationID], name: [$name], catalogueItemIDOpt: [$catalogueItemIDOpt]",
            e,
          )
        )

    override def isUniqueCatalogueItemVariantSKU(
        organizationID: OrganizationID,
        sku: CatalogueItemVariantSku,
        catalogueItemVariantIDOpt: Option[CatalogueItemVariantID],
    ): IO[ServiceError, Boolean] =
      database
        .transactionOrWiden(
          catalogueQueries.isUniqueCatalogueItemVariantSKU(organizationID, sku, catalogueItemVariantIDOpt)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to check SKU uniqueness for organizationID: [$organizationID], sku: [$sku], catalogueItemVariantIDOpt: [$catalogueItemVariantIDOpt]",
            e,
          )
        )

    override def isUniqueCatalogueItemVariantLabel(
        organizationID: OrganizationID,
        catalogueItemID: CatalogueItemID,
        label: CatalogueItemVariantLabel,
        catalogueItemVariantIDOpt: Option[CatalogueItemVariantID],
    ): IO[ServiceError, Boolean] =
      database
        .transactionOrWiden(
          catalogueQueries.isUniqueCatalogueItemVariantLabel(
            organizationID,
            catalogueItemID,
            label,
            catalogueItemVariantIDOpt,
          )
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to check label uniqueness for organizationID: [$organizationID], catalogueItemID: [$catalogueItemID], label: [$label], catalogueItemVariantIDOpt: [$catalogueItemVariantIDOpt]",
            e,
          )
        )

    private val uniqueConstraintViolationMessage: PartialFunction[String, String] = {
      case "uq_catalogue_item_variant_sku" =>
        "A catalogue item variant with the given SKU already exists in this organization"
      case "uq_catalogue_item_name" => "A catalogue item with the given name already exists in this organization"
      case "uq_catalogue_item_variant_label" =>
        "A catalogue item variant with the given label already exists for this catalogue item"
    }

    private def mergeCatalogueItemVariantUpdateInputs(
        catalogueItemVariantUpdateInputs: Option[NonEmptyList[CatalogueItemVariantUpdateInput]],
        catalogueItemVariantRowsExisting: List[CatalogueItemVariantRow],
        updatedAt: UpdatedAt,
    ): Option[NonEmptyList[CatalogueItemVariantRow]] =
      catalogueItemVariantUpdateInputs
        .flatMap(catalogueItemVariantUpdateInputsNonEmpty =>
          catalogueItemVariantUpdateInputsNonEmpty.traverse { catalogueItemVariantUpdateInput =>
            val catalogueItemVariantRowOptExisting = catalogueItemVariantRowsExisting.find(
              _.catalogueItemVariantID == catalogueItemVariantUpdateInput.catalogueItemVariantID
            )
            catalogueItemVariantRowOptExisting.map { catalogueItemVariantRowExisting =>
              catalogueItemVariantRowExisting.copy(
                sku = catalogueItemVariantUpdateInput.sku.getOrElse(catalogueItemVariantRowExisting.sku),
                label = catalogueItemVariantUpdateInput.label.getOrElse(catalogueItemVariantRowExisting.label),
                description =
                  catalogueItemVariantUpdateInput.description.getOrElse(catalogueItemVariantRowExisting.description),
                attributes =
                  catalogueItemVariantUpdateInput.attributes.getOrElse(catalogueItemVariantRowExisting.attributes),
                price = catalogueItemVariantUpdateInput.price.getOrElse(catalogueItemVariantRowExisting.price),
                sellingUnit =
                  catalogueItemVariantUpdateInput.sellingUnit.getOrElse(catalogueItemVariantRowExisting.sellingUnit),
                status = catalogueItemVariantUpdateInput.status.getOrElse(catalogueItemVariantRowExisting.status),
                updatedAt = updatedAt,
              )
            }
          }
        )

    private def generateCatalogueItemID: IO[ServiceError, CatalogueItemID] =
      idGenerator.generateID
        .map(CatalogueItemID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e =>
              ServiceError.InternalServerError.UnexpectedError(s"Failed to construct catalogueItemID: [$e]")
            )
        )

    private def generateCatalogueItemVariantID: IO[ServiceError, CatalogueItemVariantID] =
      idGenerator.generateID
        .map(CatalogueItemVariantID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e =>
              ServiceError.InternalServerError.UnexpectedError(s"Failed to construct catalogueItemVariantID: [$e]")
            )
        )

    private def buildCatalogueItemRow(
        organizationID: OrganizationID,
        catalogueItemID: CatalogueItemID,
        input: CatalogueItemInsertInput,
        instantNow: Instant,
    ): CatalogueItemRow =
      CatalogueItemRow(
        organizationID,
        catalogueItemID,
        input.name,
        input.description,
        None,
        CatalogueItemStatus.Active,
        isArchived = false,
        createdAt = CreatedAt(instantNow),
        updatedAt = UpdatedAt(instantNow),
      )

    private def buildCatalogueItemVariantRow(
        organizationID: OrganizationID,
        catalogueItemID: CatalogueItemID,
        catalogueItemVariantID: CatalogueItemVariantID,
        input: CatalogueItemVariantInsertInput,
        instantNow: Instant,
    ): CatalogueItemVariantRow =
      CatalogueItemVariantRow(
        organizationID,
        catalogueItemVariantID,
        catalogueItemID,
        input.sku,
        input.label,
        input.description,
        input.attributes,
        input.price,
        input.sellingUnit,
        input.status,
        isArchived = false,
        createdAt = CreatedAt(instantNow),
        updatedAt = UpdatedAt(instantNow),
      )
  }

  val live = ZLayer.derive[CatalogueRepositoryImpl].project[CatalogueRepository](identity)
}
