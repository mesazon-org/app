package io.mesazon.gateway.repository

import cats.data.NonEmptyList
import io.github.gaelrenoux.tranzactio.*
import io.mesazon.clock.TimeProvider
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.*
import io.mesazon.generator.IDGenerator
import org.typelevel.doobie.Transactor
import zio.*

trait UserManagementRepository {
  def insertUserDetails(
      email: Email,
      onboardStage: OnboardStage,
  ): IO[ServiceError, UserDetailsRow]

  def updateUserDetails(
      userID: UserID,
      onboardStageUpdate: OnboardStage,
      fullNameOptUpdate: Option[FullName] = None,
      phoneNumberOptUpdate: Option[PhoneNumber] = None,
  ): IO[ServiceError, Unit]

  def updateUserDetailsOptional(
      userID: UserID,
      onboardStageOptUpdate: Option[OnboardStage] = None,
      fullNameOptUpdate: Option[FullName] = None,
      phoneNumberOptUpdate: Option[PhoneNumber] = None,
  ): IO[ServiceError, Unit]

  def archiveUserDetails(userID: UserID): IO[ServiceError, Unit]

  def getUserDetails(userID: UserID): IO[ServiceError, Option[UserDetailsRow]]

  def getUserDetailsByEmail(email: Email): IO[ServiceError, Option[UserDetailsRow]]

  def getUserDetailsByUserIDs(userIDs: NonEmptyChunk[UserID]): IO[ServiceError, List[UserDetailsRow]]

  def isUniqueUserPhoneNumber(phoneNumberE164: PhoneNumberE164): IO[ServiceError, Boolean]
}

object UserManagementRepository {

  private final class UserManagementRepositoryImpl(
      database: DatabaseOps.ServiceOps[Transactor[Task]],
      timeProvider: TimeProvider,
      idGenerator: IDGenerator,
      userManagementQueries: UserManagementQueries,
  ) extends UserManagementRepository {

    override def insertUserDetails(email: Email, onboardStage: OnboardStage): IO[ServiceError, UserDetailsRow] =
      for {
        instantNow <- timeProvider.instantNow
        userID     <- idGenerator.generateID
          .map(UserID.either)
          .flatMap(
            ZIO
              .fromEither(_)
              .mapError(e => ServiceError.InternalServerError.UnexpectedError(s"Failed to construct User ID: [$e]"))
          )
        userDetailsRow = UserDetailsRow(
          userID = userID,
          email = email,
          fullName = None,
          phoneNumber = None,
          onboardStage = onboardStage,
          isArchived = false,
          createdAt = CreatedAt(instantNow),
          updatedAt = UpdatedAt(instantNow),
        )
        _ <- database
          .transactionOrWiden(
            userManagementQueries.insertUserDetails(userDetailsRow)
          )
          .mapError(
            catchUniqueConstraintViolation(
              s"Failed to insertUserDetails: [$email], [$onboardStage]",
              uniqueConstraintViolationMessage,
            )
          )
      } yield userDetailsRow

    override def updateUserDetails(
        userID: UserID,
        onboardStageUpdate: OnboardStage,
        fullNameOptUpdate: Option[FullName],
        phoneNumberOptUpdate: Option[PhoneNumber],
    ): IO[ServiceError, Unit] =
      updateUserDetailsRow(
        userID,
        Some(onboardStageUpdate),
        fullNameOptUpdate,
        phoneNumberOptUpdate,
        s"Failed to updateUserDetails: [$userID], [$onboardStageUpdate], [$fullNameOptUpdate], [$phoneNumberOptUpdate]",
      )

    override def updateUserDetailsOptional(
        userID: UserID,
        onboardStageOptUpdate: Option[OnboardStage],
        fullNameOptUpdate: Option[FullName],
        phoneNumberOptUpdate: Option[PhoneNumber],
    ): IO[ServiceError, Unit] =
      updateUserDetailsRow(
        userID,
        onboardStageOptUpdate,
        fullNameOptUpdate,
        phoneNumberOptUpdate,
        s"Failed to updateUserDetailsOptional: [$userID], [$onboardStageOptUpdate], [$fullNameOptUpdate], [$phoneNumberOptUpdate]",
      )

    override def archiveUserDetails(userID: UserID): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      _          <- database
        .transactionOrWiden(
          userManagementQueries.archiveUserDetails(userID, UpdatedAt(instantNow))
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(s"Failed to archive user details for userID: [$userID]", e)
        )
    } yield ()

    override def getUserDetails(userID: UserID): IO[ServiceError, Option[UserDetailsRow]] =
      database
        .transactionOrWiden(
          userManagementQueries.getUserDetails(userID)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(s"Failed to getUserDetails by user ID: [$userID]", e)
        )

    override def getUserDetailsByEmail(email: Email): IO[ServiceError, Option[UserDetailsRow]] =
      database
        .transactionOrWiden(
          userManagementQueries.getUserDetailsByEmail(email)
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(s"Failed to getUserDetailsByEmail: [$email]", e)
        )

    override def getUserDetailsByUserIDs(userIDs: NonEmptyChunk[UserID]): IO[ServiceError, List[UserDetailsRow]] =
      database
        .transactionOrWiden(
          userManagementQueries.getUserDetailsByUserIDs(NonEmptyList(userIDs.head, userIDs.tail.toList))
        )
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(s"Failed to getUserDetailsByUserIDs: [$userIDs]", e)
        )

    override def isUniqueUserPhoneNumber(phoneNumberE164: PhoneNumberE164): IO[ServiceError, Boolean] =
      database
        .transactionOrWiden(userManagementQueries.isUniqueUserPhoneNumber(phoneNumberE164))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to check phone number uniqueness for phoneNumberE164: [$phoneNumberE164]",
            e,
          )
        )

    private val uniqueConstraintViolationMessage: PartialFunction[String, String] = {
      case "uq_user_details_email" =>
        "The email given already belongs to a different account"
      case "uq_user_details_phone_number" =>
        "The phone number given already belongs to a different account"
    }

    private def updateUserDetailsRow(
        userID: UserID,
        onboardStageOptUpdate: Option[OnboardStage],
        fullNameOptUpdate: Option[FullName],
        phoneNumberOptUpdate: Option[PhoneNumber],
        errorMessage: String,
    ): IO[ServiceError, Unit] = for {
      instantNow <- timeProvider.instantNow
      _          <- database
        .transactionOrWiden(
          userManagementQueries.updateUserDetails(
            userID,
            onboardStageOptUpdate,
            UpdatedAt(instantNow),
            fullNameOptUpdate,
            phoneNumberOptUpdate,
          )
        )
        .mapError(catchUniqueConstraintViolation(errorMessage, uniqueConstraintViolationMessage))
    } yield ()
  }

  private def observed(repository: UserManagementRepository): UserManagementRepository = repository

  val live = ZLayer.derive[UserManagementRepositoryImpl] >>> ZLayer.fromFunction(observed)
}
