package io.mesazon.gateway.it

import com.dimafeng.testcontainers.ExposedService
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.*
import io.mesazon.gateway.repository.AuthorizationRepository
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.repository.queries.{
  AuthorizationQueries,
  OrganizationManagementQueries,
  UserManagementQueries,
}
import io.mesazon.gateway.utils.*
import io.mesazon.test.postgresql.*
import io.mesazon.test.postgresql.PostgreSQLTestClient.PostgreSQLTestClientConfig
import io.mesazon.testkit.base.*
import zio.*

class AuthorizationRepositorySpec extends ZWordSpecBase, RepositoryArbitraries, DockerComposeBase {

  override def dockerComposeFile: String = "./src/test/resources/compose/repository.yaml"

  override def exposedServices: Set[ExposedService] = PostgreSQLTestClient.ExposedServices

  override def beforeAll(): Unit = {
    super.beforeAll()

    eventually {
      withContext { context =>
        import context.*

        for {
          tableExistsAll <- ZIO.foreach(repositoryConfig.allTableNames)(tableName =>
            postgresClient.checkIfTableExists(repositoryConfig.schema, tableName)
          )

          _ = tableExistsAll.foreach(_ shouldBe true)
        } yield ()
      }
    }
  }

  override def beforeEach(): Unit = {
    super.beforeEach()

    eventually {
      withContext { context =>
        import context.*

        postgresClient.truncateTable(repositoryConfig.schema, repositoryConfig.allTableNames*)
      }
    }
  }

  "AuthorizationRepository" when {
    "getUserAccess" should {
      "return the user's onboard stage" in withContext { context =>
        import context.*

        for {
          userDetailsRow = arbitrarySample[UserDetailsRow]

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          userAccessRowOpt <- authorizationRepository.getUserAccess(userDetailsRow.userID)

          _ = userAccessRowOpt shouldBe Some(UserAccessRow(userDetailsRow.onboardStage))
        } yield ()
      }

      "return None for an archived user" in withContext { context =>
        import context.*

        for {
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(isArchived = true)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          userAccessRowOpt <- authorizationRepository.getUserAccess(userDetailsRow.userID)

          _ = userAccessRowOpt shouldBe None
        } yield ()
      }

      "return None when the user has no details" in withContext { context =>
        import context.*

        for {
          userID = arbitrarySample[UserID]

          userAccessRowOpt <- authorizationRepository.getUserAccess(userID)

          _ = userAccessRowOpt shouldBe None
        } yield ()
      }
    }

    "getOrganizationAccess" should {
      "return the onboard stage, the organization's archive flag and the user's current role for a user of the organization" in withContext {
        context =>
          import context.*

          for {
            userDetailsRow         = arbitrarySample[UserDetailsRow]
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
            organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
            )

            _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
            _ <- postgresClient.executeQuery(
              for {
                _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
                _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
              } yield ()
            )

            organizationAccessRowOpt <- authorizationRepository.getOrganizationAccess(
              organizationDetailsRow.organizationID,
              userDetailsRow.userID,
            )

            _ = organizationAccessRowOpt shouldBe Some(
              OrganizationAccessRow(
                onboardStage = userDetailsRow.onboardStage,
                isArchived = Some(false),
                userRole = Some(organizationUserRow.userRole),
              )
            )
          } yield ()
      }

      "return None for an archived user, even with a current membership" in withContext { context =>
        import context.*

        for {
          userDetailsRow         = arbitrarySample[UserDetailsRow].copy(isArchived = true)
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          organizationUserRow    = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRow.userID,
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            } yield ()
          )

          organizationAccessRowOpt <- authorizationRepository.getOrganizationAccess(
            organizationDetailsRow.organizationID,
            userDetailsRow.userID,
          )

          _ = organizationAccessRowOpt shouldBe None
        } yield ()
      }

      "return the archive flag and the user's role for an archived organization" in withContext { context =>
        import context.*

        for {
          userDetailsRow                 = arbitrarySample[UserDetailsRow]
          organizationDetailsRowArchived = arbitrarySample[OrganizationDetailsRow].copy(isArchived = true)
          organizationUserRow            = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRowArchived.organizationID,
            userID = userDetailsRow.userID,
          )

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRowArchived)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            } yield ()
          )

          organizationAccessRowOpt <- authorizationRepository.getOrganizationAccess(
            organizationDetailsRowArchived.organizationID,
            userDetailsRow.userID,
          )

          _ = organizationAccessRowOpt shouldBe Some(
            OrganizationAccessRow(
              onboardStage = userDetailsRow.onboardStage,
              isArchived = Some(true),
              userRole = Some(organizationUserRow.userRole),
            )
          )
        } yield ()
      }

      "return no role for a user outside the organization or whose membership is archived" in withContext { context =>
        import context.*

        for {
          userDetailsRow              = arbitrarySample[UserDetailsRow]
          userDetailsRowOther         = arbitrarySample[UserDetailsRow]
          organizationDetailsRow      = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          organizationUserRowArchived = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRow.userID,
            isArchived = true,
          )

          _ = userDetailsRow.userID shouldNot equal(userDetailsRowOther.userID)

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))
          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRowOther))
          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRowArchived)
            } yield ()
          )

          organizationAccessRowOpt <- authorizationRepository.getOrganizationAccess(
            organizationDetailsRow.organizationID,
            userDetailsRow.userID,
          )
          organizationAccessRowOptOther <- authorizationRepository.getOrganizationAccess(
            organizationDetailsRow.organizationID,
            userDetailsRowOther.userID,
          )

          _ = organizationAccessRowOpt shouldBe Some(
            OrganizationAccessRow(onboardStage = userDetailsRow.onboardStage, isArchived = Some(false), userRole = None)
          )
          _ = organizationAccessRowOptOther shouldBe Some(
            OrganizationAccessRow(
              onboardStage = userDetailsRowOther.onboardStage,
              isArchived = Some(false),
              userRole = None,
            )
          )
        } yield ()
      }

      "return no archive flag and no role when the organization does not exist" in withContext { context =>
        import context.*

        for {
          userDetailsRow            = arbitrarySample[UserDetailsRow]
          organizationIDNonExisting = arbitrarySample[OrganizationID]

          _ <- postgresClient.executeQuery(userManagementQueries.insertUserDetails(userDetailsRow))

          organizationAccessRowOpt <- authorizationRepository.getOrganizationAccess(
            organizationIDNonExisting,
            userDetailsRow.userID,
          )

          _ = organizationAccessRowOpt shouldBe Some(
            OrganizationAccessRow(onboardStage = userDetailsRow.onboardStage, isArchived = None, userRole = None)
          )
        } yield ()
      }

      "return None when the user has no details" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow].copy(isArchived = false)
          organizationUserRow    =
            arbitrarySample[OrganizationUserRow].copy(organizationID = organizationDetailsRow.organizationID)

          _ <- postgresClient.executeQuery(
            for {
              _ <- organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
              _ <- organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            } yield ()
          )

          organizationAccessRowOpt <- authorizationRepository.getOrganizationAccess(
            organizationDetailsRow.organizationID,
            organizationUserRow.userID,
          )

          _ = organizationAccessRowOpt shouldBe None
        } yield ()
      }
    }
  }

  private final case class Context(
      repositoryConfig: RepositoryConfig,
      postgresClient: PostgreSQLTestClient,
      userManagementQueries: UserManagementQueries,
      organizationManagementQueries: OrganizationManagementQueries,
      authorizationRepository: AuthorizationRepository,
  )

  private def withContext[A](f: Context => Task[A]): A =
    ZIO
      .serviceWithZIO[Context](f)
      .provide(
        ZLayer.fromFunction(Context.apply),
        ZLayer.succeed(
          RepositoryConfig(
            schema = "local_schema",
            userDetailsTable = "user_details",
            organizationDetailsTable = "organization_details",
            organizationUserTable = "organization_user",
          )
        ),
        ZLayer.succeed(withContainers(PostgreSQLTestClientConfig.from(_))),
        PostgreSQLTestClient.liveScoped,
        ZLayer.service[PostgreSQLTestClient].flatMap(_.get.databaseLive),
        UserManagementQueries.live,
        OrganizationManagementQueries.live,
        AuthorizationQueries.live,
        AuthorizationRepository.live,
      )
      .zioValue
}
