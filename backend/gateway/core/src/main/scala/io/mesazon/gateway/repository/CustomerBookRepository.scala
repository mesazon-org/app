package io.mesazon.gateway.repository

import cats.data.NonEmptyList
import io.github.gaelrenoux.tranzactio.DatabaseOps
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.CustomerBookRepository.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.CustomerBookQueries
import io.mesazon.generator.IDGenerator
import org.typelevel.doobie.Transactor
import zio.*

import java.time.Instant

trait CustomerBookRepository {

  def insertCustomerIndividual(
      organizationID: OrganizationID,
      customerIndividualInsertInput: CustomerIndividualInsertInput,
  ): IO[ServiceError, CustomerID]

  def updateCustomerIndividual(
      organizationID: OrganizationID,
      customerID: CustomerID,
      fullNameOptUpdate: Option[CustomerFullName] = None,
      emailsOptUpdate: Option[List[CustomerEmailEntryInput]] = None,
      phoneNumbersOptUpdate: Option[List[CustomerPhoneNumberEntryInput]] = None,
      addressesOptUpdate: Option[List[CustomerAddressEntry]] = None,
      languageOptUpdate: Option[Language] = None,
      taxIDOptUpdate: Option[Option[CustomerTaxID]] = None,
      vatIDOptUpdate: Option[Option[CustomerVatID]] = None,
  ): IO[ServiceError, Option[CustomerIndividualDetailsRow]]

  def insertCustomerBusiness(
      organizationID: OrganizationID,
      customerBusinessInsertInput: CustomerBusinessInsertInput,
  ): IO[ServiceError, CustomerID]

  def updateCustomerBusiness(
      organizationID: OrganizationID,
      customerID: CustomerID,
      businessNameOptUpdate: Option[CustomerBusinessName] = None,
      emailsOptUpdate: Option[List[CustomerEmailEntryInput]] = None,
      taxIDOptUpdate: Option[Option[CustomerTaxID]] = None,
      vatIDOptUpdate: Option[Option[CustomerVatID]] = None,
      phoneNumbersOptUpdate: Option[List[CustomerPhoneNumberEntryInput]] = None,
      addressesOptUpdate: Option[List[CustomerAddressEntry]] = None,
      languageOptUpdate: Option[Language] = None,
      customerBusinessContactUpdateInputs: List[CustomerBusinessContactUpdateInput] = Nil,
      customerBusinessContactInsertInputs: List[CustomerBusinessContactInput] = Nil,
      customerBusinessContactArchiveIDs: List[CustomerBusinessContactID] = Nil,
  ): IO[ServiceError, Option[CustomerBusinessDetailsRow]]

  def insertCustomers(
      organizationID: OrganizationID,
      customerIndividualInsertInputs: List[CustomerIndividualInsertInput],
      customerBusinessInsertInputs: List[CustomerBusinessInsertInput],
  ): IO[ServiceError, List[CustomerID]]

  def archiveCustomer(
      organizationID: OrganizationID,
      customerID: CustomerID,
  ): IO[ServiceError, Option[CustomerID]]

  def getCustomerIndividual(
      organizationID: OrganizationID,
      customerID: CustomerID,
  ): IO[ServiceError, Option[CustomerIndividualDetailsRow]]

  def getCustomerBusiness(
      organizationID: OrganizationID,
      customerID: CustomerID,
  ): IO[ServiceError, Option[CustomerBusinessWithContactsRow]]

  def getCustomerSummaries(
      organizationID: OrganizationID,
      customerIDs: List[CustomerID],
  ): IO[ServiceError, List[CustomerSummaryRow]]

  def isUniqueCustomerName(
      organizationID: OrganizationID,
      customerName: CustomerName,
      customerType: CustomerType,
      customerIDOpt: Option[CustomerID],
  ): IO[ServiceError, Boolean]

  def isUniqueCustomerBusinessContactFullName(
      organizationID: OrganizationID,
      customerID: CustomerID,
      businessContactFullName: CustomerBusinessContactFullName,
      customerBusinessContactIDOpt: Option[CustomerBusinessContactID],
  ): IO[ServiceError, Boolean]
}

object CustomerBookRepository {

  private final class CustomerBookRepositoryImpl(
      database: DatabaseOps.ServiceOps[Transactor[Task]],
      customerBookQueries: CustomerBookQueries,
      timeProvider: TimeProvider,
      idGenerator: IDGenerator,
  ) extends CustomerBookRepository {

    private val uniqueConstraintViolationMessage: PartialFunction[String, String] = {
      case "uq_customer_name" => "A customer with the given name already exists in this organization"
      case "uq_customer_business_contact_full_name" =>
        "A business contact with the given full name already exists for this business"
    }

    private def mergeCustomerBusinessContactUpdateInputs(
        customerBusinessContactUpdateInputsNonEmptyOpt: Option[NonEmptyList[CustomerBusinessContactUpdateInput]],
        customerBusinessContactRowsExisting: List[CustomerBusinessContactRow],
        updatedAt: UpdatedAt,
    ): Option[NonEmptyList[CustomerBusinessContactRow]] =
      customerBusinessContactUpdateInputsNonEmptyOpt.flatMap(customerBusinessContactUpdateInputsNonEmpty =>
        customerBusinessContactUpdateInputsNonEmpty.traverse { customerBusinessContactUpdateInput =>
          customerBusinessContactRowsExisting
            .find(
              _.customerBusinessContactID == customerBusinessContactUpdateInput.customerBusinessContactID
            )
            .map { customerBusinessContactRowExisting =>
              customerBusinessContactRowExisting.copy(
                fullName =
                  customerBusinessContactUpdateInput.fullName.getOrElse(customerBusinessContactRowExisting.fullName),
                role = customerBusinessContactUpdateInput.role.getOrElse(customerBusinessContactRowExisting.role),
                email = customerBusinessContactUpdateInput.email.getOrElse(customerBusinessContactRowExisting.email),
                phoneNumber = customerBusinessContactUpdateInput.phoneNumber
                  .getOrElse(customerBusinessContactRowExisting.phoneNumber),
                updatedAt = updatedAt,
              )
            }
        }
      )

    private def generateCustomerID: IO[ServiceError, CustomerID] =
      idGenerator.generateID
        .map(CustomerID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e => ServiceError.InternalServerError.UnexpectedError(s"Failed to construct customerID: [$e]"))
        )

    private def generateCustomerBusinessContactID: IO[ServiceError, CustomerBusinessContactID] =
      idGenerator.generateID
        .map(CustomerBusinessContactID.either)
        .flatMap(
          ZIO
            .fromEither(_)
            .mapError(e =>
              ServiceError.InternalServerError.UnexpectedError(s"Failed to construct customerBusinessContactID: [$e]")
            )
        )

    private def buildCustomerIndividualDetailsRow(
        organizationID: OrganizationID,
        customerID: CustomerID,
        customerIndividualInsertInput: CustomerIndividualInsertInput,
        instantNow: Instant,
    ): CustomerIndividualDetailsRow =
      CustomerIndividualDetailsRow(
        organizationID,
        customerID,
        customerIndividualInsertInput.fullName,
        customerIndividualInsertInput.taxID,
        customerIndividualInsertInput.vatID,
        customerIndividualInsertInput.emails,
        customerIndividualInsertInput.phoneNumbers,
        customerIndividualInsertInput.addresses,
        customerIndividualInsertInput.language,
        isArchived = false,
        createdAt = CreatedAt(instantNow),
        updatedAt = UpdatedAt(instantNow),
      )

    private def buildCustomerBusinessDetailsRow(
        organizationID: OrganizationID,
        customerID: CustomerID,
        customerBusinessInsertInput: CustomerBusinessInsertInput,
        instantNow: Instant,
    ): CustomerBusinessDetailsRow =
      CustomerBusinessDetailsRow(
        organizationID,
        customerID,
        customerBusinessInsertInput.businessName,
        customerBusinessInsertInput.taxID,
        customerBusinessInsertInput.vatID,
        customerBusinessInsertInput.emails,
        customerBusinessInsertInput.phoneNumbers,
        customerBusinessInsertInput.addresses,
        customerBusinessInsertInput.language,
        isArchived = false,
        createdAt = CreatedAt(instantNow),
        updatedAt = UpdatedAt(instantNow),
      )

    private def buildCustomerBusinessContactRows(
        organizationID: OrganizationID,
        customerID: CustomerID,
        customerBusinessContactInputs: List[CustomerBusinessContactInput],
        instantNow: Instant,
    ): IO[ServiceError, List[CustomerBusinessContactRow]] =
      ZIO.foreach(customerBusinessContactInputs) { customerBusinessContactInput =>
        generateCustomerBusinessContactID.map { customerBusinessContactID =>
          CustomerBusinessContactRow(
            organizationID,
            customerID,
            customerBusinessContactID,
            customerBusinessContactInput.fullName,
            customerBusinessContactInput.role,
            customerBusinessContactInput.email,
            customerBusinessContactInput.phoneNumber,
            CreatedAt(instantNow),
            UpdatedAt(instantNow),
            isArchived = false,
          )
        }
      }

    override def insertCustomerIndividual(
        organizationID: OrganizationID,
        customerIndividualInsertInput: CustomerIndividualInsertInput,
    ): IO[ServiceError, CustomerID] = for {
      instantNow <- timeProvider.instantNow
      customerID <- generateCustomerID
      customerIndividualDetailsRow = buildCustomerIndividualDetailsRow(
        organizationID,
        customerID,
        customerIndividualInsertInput,
        instantNow,
      )
      _ <- database
        .transactionOrWiden(
          customerBookQueries.insertCustomerIndividualDetailsRow(customerIndividualDetailsRow)
        )
        .mapError(
          catchUniqueConstraintViolation(
            s"Failed to insert customer individual with ID: [$customerID]",
            uniqueConstraintViolationMessage,
          )
        )
    } yield customerID

    override def updateCustomerIndividual(
        organizationID: OrganizationID,
        customerID: CustomerID,
        fullNameOptUpdate: Option[CustomerFullName],
        emailsOptUpdate: Option[List[CustomerEmailEntryInput]],
        phoneNumbersOptUpdate: Option[List[CustomerPhoneNumberEntryInput]],
        addressesOptUpdate: Option[List[CustomerAddressEntry]],
        languageOptUpdate: Option[Language],
        taxIDOptUpdate: Option[Option[CustomerTaxID]],
        vatIDOptUpdate: Option[Option[CustomerVatID]],
    ): IO[ServiceError, Option[CustomerIndividualDetailsRow]] = for {
      instantNow                             <- timeProvider.instantNow
      customerIndividualDetailsRowUpdatedOpt <- database
        .transactionOrWiden(
          customerBookQueries.updateCustomerIndividualDetailsRow(
            organizationID,
            customerID,
            UpdatedAt(instantNow),
            fullNameOptUpdate,
            emailsOptUpdate,
            phoneNumbersOptUpdate,
            addressesOptUpdate,
            languageOptUpdate,
            taxIDOptUpdate,
            vatIDOptUpdate,
          )
        )
        .mapError(
          catchUniqueConstraintViolation(
            s"Failed to update customer individual with ID: [$customerID]",
            uniqueConstraintViolationMessage,
          )
        )
    } yield customerIndividualDetailsRowUpdatedOpt

    override def insertCustomerBusiness(
        organizationID: OrganizationID,
        customerBusinessInsertInput: CustomerBusinessInsertInput,
    ): IO[ServiceError, CustomerID] = for {
      instantNow                  <- timeProvider.instantNow
      customerID                  <- generateCustomerID
      customerBusinessContactRows <- buildCustomerBusinessContactRows(
        organizationID,
        customerID,
        customerBusinessInsertInput.customerBusinessContacts,
        instantNow,
      )
      customerBusinessDetailsRow = buildCustomerBusinessDetailsRow(
        organizationID,
        customerID,
        customerBusinessInsertInput,
        instantNow,
      )
      _ <- database
        .transactionOrWiden(
          for {
            _ <- customerBookQueries.insertCustomerBusinessDetailsRow(customerBusinessDetailsRow)
            _ <- customerBookQueries.insertCustomerBusinessContactRows(customerBusinessContactRows)
          } yield ()
        )
        .mapError(
          catchUniqueConstraintViolation(
            s"Failed to insert customer business with ID: [$customerID]",
            uniqueConstraintViolationMessage,
          )
        )
    } yield customerID

    override def updateCustomerBusiness(
        organizationID: OrganizationID,
        customerID: CustomerID,
        businessNameOptUpdate: Option[CustomerBusinessName],
        emailsOptUpdate: Option[List[CustomerEmailEntryInput]],
        taxIDOptUpdate: Option[Option[CustomerTaxID]],
        vatIDOptUpdate: Option[Option[CustomerVatID]],
        phoneNumbersOptUpdate: Option[List[CustomerPhoneNumberEntryInput]],
        addressesOptUpdate: Option[List[CustomerAddressEntry]],
        languageOptUpdate: Option[Language],
        customerBusinessContactUpdateInputs: List[CustomerBusinessContactUpdateInput],
        customerBusinessContactInsertInputs: List[CustomerBusinessContactInput],
        customerBusinessContactArchiveIDs: List[CustomerBusinessContactID],
    ): IO[ServiceError, Option[CustomerBusinessDetailsRow]] = for {
      instantNow <- timeProvider.instantNow
      updatedAt = UpdatedAt(instantNow)
      customerBusinessContactRowsInsert <- buildCustomerBusinessContactRows(
        organizationID,
        customerID,
        customerBusinessContactInsertInputs,
        instantNow,
      )
      customerBusinessDetailsRowUpdatedOpt <- database.transactionOrWiden {
        for {
          customerBusinessDetailsRowUpdatedOpt <- customerBookQueries.updateCustomerBusinessDetailsRow(
            organizationID,
            customerID,
            updatedAt,
            businessNameOptUpdate,
            emailsOptUpdate,
            taxIDOptUpdate,
            vatIDOptUpdate,
            phoneNumbersOptUpdate,
            addressesOptUpdate,
            languageOptUpdate,
          )
          _ <- customerBusinessDetailsRowUpdatedOpt match {
            case None    => ZIO.unit
            case Some(_) =>
              for {
                customerBusinessContactUpdateInputsNonEmptyOpt = NonEmptyList.fromList(
                  customerBusinessContactUpdateInputs
                )
                customerBusinessContactRowsOpt <- ZIO.foreach(customerBusinessContactUpdateInputsNonEmptyOpt)(
                  customerBusinessContactUpdateInputsNonEmpty =>
                    customerBookQueries.getCustomerBusinessContactRowsByIDs(
                      organizationID,
                      customerID,
                      customerBusinessContactUpdateInputsNonEmpty.map(_.customerBusinessContactID),
                    )
                )
                _ <- customerBusinessContactRowsOpt match {
                  case None                              => ZIO.unit
                  case Some(customerBusinessContactRows) =>
                    if (customerBusinessContactRows.size != customerBusinessContactUpdateInputs.size)
                      ZIO.fail(
                        ServiceError.InternalServerError.UnexpectedError(
                          s"Failed to update customer business with ID: [$customerID]. Some customer business contact IDs do not exist, belong to another customer business, or are archived. Requested: [${customerBusinessContactUpdateInputs.map(_.customerBusinessContactID)}], Found: [${customerBusinessContactRows}]"
                        )
                      )
                    else ZIO.unit
                }
                customerBusinessContactRowsUpdatedNonEmptyOpt = mergeCustomerBusinessContactUpdateInputs(
                  customerBusinessContactUpdateInputsNonEmptyOpt,
                  customerBusinessContactRowsOpt.getOrElse(Nil),
                  updatedAt,
                )
                _ <- ZIO.foreach(NonEmptyList.fromList(customerBusinessContactArchiveIDs))(customerBusinessContactIDs =>
                  customerBookQueries.archiveCustomerBusinessContactRows(
                    organizationID,
                    customerID,
                    customerBusinessContactIDs,
                    updatedAt,
                  )
                )
                _ <- ZIO.foreach(customerBusinessContactRowsUpdatedNonEmptyOpt)(
                  customerBusinessContactRowsUpdatedNonEmpty =>
                    customerBookQueries.updateCustomerBusinessContactRows(
                      organizationID,
                      customerID,
                      customerBusinessContactRowsUpdatedNonEmpty,
                    )
                )
                _ <- customerBookQueries.insertCustomerBusinessContactRows(customerBusinessContactRowsInsert)
              } yield ()
          }
        } yield customerBusinessDetailsRowUpdatedOpt
      }.mapError {
        case serviceError: ServiceError => serviceError
        case throwable                  =>
          catchUniqueConstraintViolation(
            s"Failed to update customer business with ID: [$customerID]",
            uniqueConstraintViolationMessage,
          )(throwable)
      }
    } yield customerBusinessDetailsRowUpdatedOpt

    override def insertCustomers(
        organizationID: OrganizationID,
        customerIndividualInsertInputs: List[CustomerIndividualInsertInput],
        customerBusinessInsertInputs: List[CustomerBusinessInsertInput],
    ): IO[ServiceError, List[CustomerID]] = for {
      instantNow                                    <- timeProvider.instantNow
      customerIDsWithCustomerIndividualInsertInputs <- ZIO.foreach(customerIndividualInsertInputs)(
        customerIndividualInsertInput =>
          generateCustomerID.map(customerID =>
            (customerID = customerID, customerIndividualInsertInput = customerIndividualInsertInput)
          )
      )
      customerIDsWithCustomerBusinessInsertInputs <- ZIO.foreach(customerBusinessInsertInputs)(
        customerBusinessInsertInput =>
          generateCustomerID.map(customerID =>
            (customerID = customerID, customerBusinessInsertInput = customerBusinessInsertInput)
          )
      )
      customerIndividualDetailsRows = customerIDsWithCustomerIndividualInsertInputs.map(
        customerIDWithCustomerIndividualInsertInput =>
          buildCustomerIndividualDetailsRow(
            organizationID,
            customerIDWithCustomerIndividualInsertInput.customerID,
            customerIDWithCustomerIndividualInsertInput.customerIndividualInsertInput,
            instantNow,
          )
      )
      customerBusinessInsertRows <- ZIO.foreach(customerIDsWithCustomerBusinessInsertInputs)(
        customerIDWithCustomerBusinessInsertInput =>
          buildCustomerBusinessContactRows(
            organizationID,
            customerIDWithCustomerBusinessInsertInput.customerID,
            customerIDWithCustomerBusinessInsertInput.customerBusinessInsertInput.customerBusinessContacts,
            instantNow,
          ).map(customerBusinessContactRows =>
            (
              customerBusinessDetailsRow = buildCustomerBusinessDetailsRow(
                organizationID,
                customerIDWithCustomerBusinessInsertInput.customerID,
                customerIDWithCustomerBusinessInsertInput.customerBusinessInsertInput,
                instantNow,
              ),
              customerBusinessContactRows = customerBusinessContactRows,
            )
          )
      )
      _ <- database
        .transactionOrWiden(
          for {
            _ <- customerBookQueries.insertCustomerIndividualDetailsRows(customerIndividualDetailsRows)
            _ <- customerBookQueries.insertCustomerBusinessDetailsRows(
              customerBusinessInsertRows.map(_.customerBusinessDetailsRow)
            )
            _ <- customerBookQueries.insertCustomerBusinessContactRows(
              customerBusinessInsertRows.flatMap(_.customerBusinessContactRows)
            )
          } yield ()
        )
        .mapError(
          catchUniqueConstraintViolation(
            s"Failed to insert customers for organization ID: [$organizationID]",
            uniqueConstraintViolationMessage,
          )
        )
    } yield customerIDsWithCustomerIndividualInsertInputs.map(
      _.customerID
    ) ++ customerIDsWithCustomerBusinessInsertInputs.map(_.customerID)

    override def archiveCustomer(
        organizationID: OrganizationID,
        customerID: CustomerID,
    ): IO[ServiceError, Option[CustomerID]] = for {
      instantNow            <- timeProvider.instantNow
      customerIDArchivedOpt <- database
        .transactionOrWiden(
          customerBookQueries.archiveCustomerRow(organizationID, customerID, UpdatedAt(instantNow))
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to archive customer with ID: [$customerID]",
            e,
          )
        )
    } yield customerIDArchivedOpt

    override def getCustomerIndividual(
        organizationID: OrganizationID,
        customerID: CustomerID,
    ): IO[ServiceError, Option[CustomerIndividualDetailsRow]] =
      database
        .transactionOrWiden(
          customerBookQueries.getCustomerIndividualDetailsRow(organizationID, customerID)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get customer individual with ID: [$customerID]",
            e,
          )
        )

    override def getCustomerBusiness(
        organizationID: OrganizationID,
        customerID: CustomerID,
    ): IO[ServiceError, Option[CustomerBusinessWithContactsRow]] =
      database
        .transactionOrWiden(customerBookQueries.getCustomerBusinessWithContactsRow(organizationID, customerID))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get customer business with ID: [$customerID]",
            e,
          )
        )

    override def getCustomerSummaries(
        organizationID: OrganizationID,
        customerIDs: List[CustomerID],
    ): IO[ServiceError, List[CustomerSummaryRow]] =
      database
        .transactionOrWiden(customerBookQueries.getCustomerSummaryRows(organizationID, customerIDs))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get customer summaries for organization ID: [$organizationID], customer IDs: [${customerIDs.mkString(", ")}]",
            e,
          )
        )

    override def isUniqueCustomerName(
        organizationID: OrganizationID,
        customerName: CustomerName,
        customerType: CustomerType,
        customerIDOpt: Option[CustomerID],
    ): IO[ServiceError, Boolean] =
      database
        .transactionOrWiden(
          customerBookQueries.isUniqueCustomerName(organizationID, customerName, customerType, customerIDOpt)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to check name uniqueness for organizationID: [$organizationID], name: [$customerName], customerType: [$customerType], customerIDOpt: [$customerIDOpt]",
            e,
          )
        )

    override def isUniqueCustomerBusinessContactFullName(
        organizationID: OrganizationID,
        customerID: CustomerID,
        businessContactFullName: CustomerBusinessContactFullName,
        customerBusinessContactIDOpt: Option[CustomerBusinessContactID],
    ): IO[ServiceError, Boolean] =
      database
        .transactionOrWiden(
          customerBookQueries.isUniqueCustomerBusinessContactFullName(
            organizationID,
            customerID,
            businessContactFullName,
            customerBusinessContactIDOpt,
          )
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to check business contact full name uniqueness for organizationID: [$organizationID], customerID: [$customerID], businessContactFullName: [$businessContactFullName], customerBusinessContactIDOpt: [$customerBusinessContactIDOpt]",
            e,
          )
        )

  }

  case class CustomerEmailEntryInput(
      email: CustomerEmail,
      isDefault: Boolean,
  )

  case class CustomerPhoneNumberEntryInput(
      phoneNumber: CustomerPhoneNumber,
      isDefault: Boolean,
  )

  case class CustomerBusinessContactInput(
      fullName: CustomerBusinessContactFullName,
      role: Option[CustomerBusinessContactRole],
      email: Option[CustomerEmail],
      phoneNumber: Option[CustomerPhoneNumber],
  )

  case class CustomerBusinessContactUpdateInput(
      customerBusinessContactID: CustomerBusinessContactID,
      fullName: Option[CustomerBusinessContactFullName],
      role: Option[Option[CustomerBusinessContactRole]],
      email: Option[Option[CustomerEmail]],
      phoneNumber: Option[Option[CustomerPhoneNumber]],
  )

  case class CustomerIndividualInsertInput(
      fullName: CustomerFullName,
      emails: List[CustomerEmailEntryInput],
      phoneNumbers: List[CustomerPhoneNumberEntryInput],
      addresses: List[CustomerAddressEntry],
      language: Language,
      taxID: Option[CustomerTaxID],
      vatID: Option[CustomerVatID],
  )

  case class CustomerBusinessInsertInput(
      businessName: CustomerBusinessName,
      emails: List[CustomerEmailEntryInput],
      taxID: Option[CustomerTaxID],
      vatID: Option[CustomerVatID],
      phoneNumbers: List[CustomerPhoneNumberEntryInput],
      addresses: List[CustomerAddressEntry],
      language: Language,
      customerBusinessContacts: List[CustomerBusinessContactInput],
  )

  val live = ZLayer.derive[CustomerBookRepositoryImpl].project[CustomerBookRepository](identity)
}
