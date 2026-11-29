package io.mesazon.gateway.repository

import io.github.gaelrenoux.tranzactio.DatabaseOps
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.*
import org.typelevel.doobie.Transactor
import zio.*

trait AuthorizationRepository {
  def getUserAccess(userID: UserID): IO[ServiceError, Option[UserAccessRow]]

  def getOrganizationAccess(
      organizationID: OrganizationID,
      userID: UserID,
  ): IO[ServiceError, Option[OrganizationAccessRow]]
}

object AuthorizationRepository {

  private final class AuthorizationRepositoryImpl(
      database: DatabaseOps.ServiceOps[Transactor[Task]],
      authorizationQueries: AuthorizationQueries,
  ) extends AuthorizationRepository {

    override def getUserAccess(userID: UserID): IO[ServiceError, Option[UserAccessRow]] =
      database
        .transactionOrWiden(authorizationQueries.getUserAccessRow(userID))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get user access for user ID: [$userID]",
            e,
          )
        )

    override def getOrganizationAccess(
        organizationID: OrganizationID,
        userID: UserID,
    ): IO[ServiceError, Option[OrganizationAccessRow]] =
      database
        .transactionOrWiden(authorizationQueries.getOrganizationAccessRow(organizationID, userID))
        .mapError(e =>
          ServiceError.InternalServerError.RepositoryError(
            s"Failed to get organization access for organization ID: [$organizationID] and user ID: [$userID]",
            e,
          )
        )
  }

  val live = ZLayer.derive[AuthorizationRepositoryImpl].project[AuthorizationRepository](identity)
}
