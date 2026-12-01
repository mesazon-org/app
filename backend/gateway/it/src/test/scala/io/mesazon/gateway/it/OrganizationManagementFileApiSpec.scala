package io.mesazon.gateway.it

import com.dimafeng.testcontainers.DockerComposeContainer
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.it.client.GatewayClient
import io.mesazon.gateway.it.client.GatewayClient.given
import io.mesazon.gateway.it.harness.GatewayAcceptanceTest
import io.mesazon.gateway.repository.domain.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.utils.*
import io.mesazon.testkit.base.*
import org.scalatest.DoNotDiscover
import sttp.model.*
import zio.*
import zio.stream.ZStream

@DoNotDiscover
class OrganizationManagementFileApiSpec(dockerComposeContainer: => DockerComposeContainer)
    extends GatewayAcceptanceTest(dockerComposeContainer),
      SmithyArbitraries,
      RepositoryArbitraries,
      IronRefinedTypeTransformer {

  // Mirrors the gateway container's s3-client-organization-media config (application.conf)
  private val organizationMediaBucket          = "organization-media"
  private val organizationLogoBucketPathPrefix = "organization/logos"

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
        _ <- s3TestClient.emptyAllBuckets()
      } yield ()
    }
  }

  "Organization Management File Service API" when {
    "/organization-management/file/upload/image/logo" should {
      "successfully upload the logo, store the original and normalized objects in S3, save the logo asset and move the organization to LogoProvided" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(
                logoImageAsset = None
              )

            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

            organizationUserRoleAllowed <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
              userRole = organizationUserRoleAllowed,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
            organizationID                        = organizationDetailsRow.organizationID
            organizationLogoImageBytes <- ZStream
              .fromResource(
                s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
              )
              .runCollect

            organizationManagementFileUploadImageLogoPostResponse <- gatewayClient
              .organizationManagementFileUploadImageLogoPost[smithy.InternalServerError](
                Some(organizationID),
                Some(organizationLogoImageOriginalFileName),
                organizationLogoImageBytes,
                Some(accessJwt.accessToken),
              )

            _ = organizationManagementFileUploadImageLogoPostResponse.code shouldBe StatusCode.Ok
            _ = assert(organizationManagementFileUploadImageLogoPostResponse.body.isRight)

            expectedBucketKeyPrefix = s"$organizationLogoBucketPathPrefix/${organizationID.value}"

            organizationLogoImageOriginalObjectBytes <- s3TestClient.getObject(
              organizationMediaBucket,
              s"$expectedBucketKeyPrefix/original",
            )
            organizationLogoImageNormalizedObjectBytes <- s3TestClient.getObject(
              organizationMediaBucket,
              s"$expectedBucketKeyPrefix/normalized",
            )

            _ = organizationLogoImageOriginalObjectBytes shouldBe organizationLogoImageBytes

            _ = organizationLogoImageNormalizedObjectBytes.size should be > 0

            organizationDetailsRowUpdated <- postgresClient
              .executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
              .map(_.head)

            _ = organizationDetailsRowUpdated.organizationStage shouldBe OrganizationStage.LogoProvided

            imageAsset = organizationDetailsRowUpdated.logoImageAsset.value.value

            _ = imageAsset.imageOriginalFileName shouldBe organizationLogoImageOriginalFileName
            _ = imageAsset.imageOriginalS3BucketKey.value shouldBe s"$expectedBucketKeyPrefix/original"
            _ = imageAsset.imageNormalizedS3BucketKey.value shouldBe s"$expectedBucketKeyPrefix/normalized"
          } yield ()
      }

      "successfully overwrite the saved logo on a repeat logo upload" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(
              logoImageAsset = None
            )

          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

          organizationUserRoleAllowed <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRow.userID,
            userRole = organizationUserRoleAllowed,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationLogoImageOriginalFileNameFirst  = ImageOriginalFileName.assume("organization-logo-first.jpeg")
          organizationLogoImageOriginalFileNameSecond = ImageOriginalFileName.assume("organization-logo-second.jpeg")
          organizationID                              = organizationDetailsRow.organizationID
          organizationLogoImageBytes <- ZStream
            .fromResource("assets-test/OrganizationManagementFileApiSpec/image-1.jpeg")
            .runCollect

          organizationManagementFileUploadImageLogoPostResponseFirst <- gatewayClient
            .organizationManagementFileUploadImageLogoPost[smithy.InternalServerError](
              Some(organizationID),
              Some(organizationLogoImageOriginalFileNameFirst),
              organizationLogoImageBytes,
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementFileUploadImageLogoPostResponseFirst.code shouldBe StatusCode.Ok

          organizationDetailsRowAfterFirstUpload <- postgresClient
            .executeQuery(organizationManagementQueries.getAllOrganizationDetailsRowsTesting)
            .map(_.head)

          organizationManagementFileUploadImageLogoPostResponseSecond <- gatewayClient
            .organizationManagementFileUploadImageLogoPost[smithy.InternalServerError](
              Some(organizationID),
              Some(organizationLogoImageOriginalFileNameSecond),
              organizationLogoImageBytes,
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementFileUploadImageLogoPostResponseSecond.code shouldBe StatusCode.Ok

          expectedBucketKeyPrefix          = s"$organizationLogoBucketPathPrefix/${organizationID.value}"
          organizationLogoImageAssetSecond = OrganizationLogoImageAsset.assume(
            ImageAsset(
              imageOriginalS3BucketKey = ImageOriginalS3BucketKey.assume(s"$expectedBucketKeyPrefix/original"),
              imageNormalizedS3BucketKey = ImageNormalizedS3BucketKey.assume(s"$expectedBucketKeyPrefix/normalized"),
              imageOriginalFileName = organizationLogoImageOriginalFileNameSecond,
            )
          )

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll should have size 1
          _ = organizationDetailsRowsAll.head.organizationStage shouldBe OrganizationStage.LogoProvided
          _ = organizationDetailsRowsAll.head.logoImageAsset shouldBe Some(organizationLogoImageAssetSecond)
          _ = organizationDetailsRowsAll.head.logoImageAsset shouldNot equal(
            organizationDetailsRowAfterFirstUpload.logoImageAsset
          )

          organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

          _ = organizationMediaS3BucketKeysAll should contain theSameElementsAs List(
            s"$expectedBucketKeyPrefix/original",
            s"$expectedBucketKeyPrefix/normalized",
          )

          organizationLogoImageOriginalObjectBytes <- s3TestClient.getObject(
            organizationMediaBucket,
            s"$expectedBucketKeyPrefix/original",
          )

          _ = organizationLogoImageOriginalObjectBytes shouldBe organizationLogoImageBytes
        } yield ()
      }

      "fail with BadRequest when the file name header is missing" in withContext { context =>
        import context.*

        for {
          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

          organizationUserRoleAllowed <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
            userID = userDetailsRow.userID,
            userRole = organizationUserRoleAllowed,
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

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationLogoImageBytes <- ZStream
            .fromResource("assets-test/OrganizationManagementFileApiSpec/image-1.jpeg")
            .runCollect

          organizationManagementFileUploadImageLogoPostResponse <- gatewayClient
            .organizationManagementFileUploadImageLogoPost[smithy.BadRequest](
              Some(organizationUserRow.organizationID),
              None,
              organizationLogoImageBytes,
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementFileUploadImageLogoPostResponse.code shouldBe StatusCode.BadRequest
          _ = organizationManagementFileUploadImageLogoPostResponse.body.left.value shouldBe smithy.BadRequest()

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

          organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

          _ = organizationMediaS3BucketKeysAll shouldBe empty
        } yield ()
      }

      "fail with InternalServerError when the uploaded file is not a supported image" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(
              logoImageAsset = None
            )

          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

          organizationUserRoleAllowed <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
          organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
            organizationID = organizationDetailsRow.organizationID,
            userID = userDetailsRow.userID,
            userRole = organizationUserRoleAllowed,
          )

          _ <- postgresClient.executeQuery(
            authorizationQueries.insertUserOrganizationRowsTesting(
              userDetailsRow,
              organizationDetailsRow,
              organizationUserRow,
            )
          )

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("malformed-1.png")
          organizationID                        = organizationDetailsRow.organizationID
          organizationLogoImageBytes <- ZStream
            .fromResource(
              s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
            )
            .runCollect

          organizationManagementFileUploadImageLogoPostResponse <- gatewayClient
            .organizationManagementFileUploadImageLogoPost[smithy.InternalServerError](
              Some(organizationID),
              Some(organizationLogoImageOriginalFileName),
              organizationLogoImageBytes,
              Some(accessJwt.accessToken),
            )

          _ = organizationManagementFileUploadImageLogoPostResponse.code shouldBe StatusCode.InternalServerError
          _ = organizationManagementFileUploadImageLogoPostResponse.body.left.value shouldBe smithy
            .InternalServerError()

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

          expectedBucketKeyPrefix = s"$organizationLogoBucketPathPrefix/${organizationID.value}"

          organizationLogoImageOriginalObjectBytesEither <- s3TestClient
            .getObject(organizationMediaBucket, s"$expectedBucketKeyPrefix/original")
            .either
          organizationLogoImageNormalizedObjectBytesEither <- s3TestClient
            .getObject(organizationMediaBucket, s"$expectedBucketKeyPrefix/normalized")
            .either

          _ = organizationLogoImageOriginalObjectBytesEither.isLeft shouldBe true

          _ = organizationLogoImageNormalizedObjectBytesEither.isLeft shouldBe true
        } yield ()
      }
    }

    "middleware" should {
      "fail with a BadRequest when the organization id header is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None)

          _ <- postgresClient.executeQuery(
            organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
          )

          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

          _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

          accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

          organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
          organizationLogoImageBytes <- ZStream
            .fromResource(
              s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
            )
            .runCollect

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.BadRequest](
                None,
                Some(organizationLogoImageOriginalFileName),
                organizationLogoImageBytes,
                Some(accessJwt.accessToken),
              )
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.BadRequest)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.BadRequest()))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

          organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

          _ = organizationMediaS3BucketKeysAll shouldBe empty
        } yield ()
      }

      "fail with an Unauthorized when the access token is missing on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None)

          _ <- postgresClient.executeQuery(
            organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
          )

          organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
          organizationLogoImageBytes <- ZStream
            .fromResource(
              s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
            )
            .runCollect

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.Unauthorized](
                Some(organizationDetailsRow.organizationID),
                Some(organizationLogoImageOriginalFileName),
                organizationLogoImageBytes,
                None,
              )
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.Unauthorized()))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

          organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

          _ = organizationMediaS3BucketKeysAll shouldBe empty
        } yield ()
      }

      "fail with an Unauthorized when the access token is invalid on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None)

          _ <- postgresClient.executeQuery(
            organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
          )

          organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
          organizationLogoImageBytes <- ZStream
            .fromResource(
              s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
            )
            .runCollect

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.Unauthorized](
                Some(organizationDetailsRow.organizationID),
                Some(organizationLogoImageOriginalFileName),
                organizationLogoImageBytes,
                Some(AccessToken("invalidtoken")),
              )
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.Unauthorized)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.Unauthorized()))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

          organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

          _ = organizationMediaS3BucketKeysAll shouldBe empty
        } yield ()
      }

      "fail with a Forbidden when the user is not in a completed onboard stage on every endpoint" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None)

            onboardStageInvalid <- Random
              .shuffle(OnboardStage.values.toList diff OnboardStage.completedStages)
              .map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStageInvalid)

            organizationUserRoleAllowed <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
              userRole = organizationUserRoleAllowed,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
            organizationLogoImageBytes <- ZStream
              .fromResource(
                s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
              )
              .runCollect

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(organizationLogoImageOriginalFileName),
                  organizationLogoImageBytes,
                  Some(accessJwt.accessToken),
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.Forbidden()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

            _ = organizationMediaS3BucketKeysAll shouldBe empty
          } yield ()
      }

      "fail with a Forbidden when the organization user role is not allowed on every endpoint" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None)

            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

            organizationUserRoleInvalid <- Random
              .shuffle(OrganizationUserRole.values.toList diff OrganizationUserRole.adminRoles)
              .map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userDetailsRow.userID,
              userRole = organizationUserRoleInvalid,
            )

            _ <- postgresClient.executeQuery(
              authorizationQueries.insertUserOrganizationRowsTesting(
                userDetailsRow,
                organizationDetailsRow,
                organizationUserRow,
              )
            )

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
            organizationLogoImageBytes <- ZStream
              .fromResource(
                s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
              )
              .runCollect

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.Forbidden](
                  Some(organizationDetailsRow.organizationID),
                  Some(organizationLogoImageOriginalFileName),
                  organizationLogoImageBytes,
                  Some(accessJwt.accessToken),
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.Forbidden)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.Forbidden()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

            _ = organizationMediaS3BucketKeysAll shouldBe empty
          } yield ()
      }

      "fail with an InternalServerError when the user details do not exist on every endpoint" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None)

            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
            )

            userID = arbitrarySample[UserID]

            organizationUserRoleAllowed <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userID,
              userRole = organizationUserRoleAllowed,
            )

            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            )

            accessJwt <- jwtService.generateAccessToken(userID)

            organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
            organizationLogoImageBytes <- ZStream
              .fromResource(
                s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
              )
              .runCollect

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.InternalServerError](
                  Some(organizationDetailsRow.organizationID),
                  Some(organizationLogoImageOriginalFileName),
                  organizationLogoImageBytes,
                  Some(accessJwt.accessToken),
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.InternalServerError()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

            _ = organizationMediaS3BucketKeysAll shouldBe empty
          } yield ()
      }

      "fail with an InternalServerError when the user's account is archived on every endpoint" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None)

            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
            )

            userDetailsRowArchived = arbitrarySample[UserDetailsRow].copy(
              onboardStage = OnboardStage.PhoneVerified,
              isArchived = true,
            )

            userID = userDetailsRowArchived.userID

            organizationUserRoleAllowed <- Random.shuffle(OrganizationUserRole.adminRoles).map(_.head)
            organizationUserRow = arbitrarySample[OrganizationUserRow].copy(
              organizationID = organizationDetailsRow.organizationID,
              userID = userID,
              userRole = organizationUserRoleAllowed,
            )

            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationUserRow(organizationUserRow)
            )

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRowArchived))

            accessJwt <- jwtService.generateAccessToken(userID)

            organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
            organizationLogoImageBytes <- ZStream
              .fromResource(
                s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
              )
              .runCollect

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.InternalServerError](
                  Some(organizationDetailsRow.organizationID),
                  Some(organizationLogoImageOriginalFileName),
                  organizationLogoImageBytes,
                  Some(accessJwt.accessToken),
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.InternalServerError()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

            _ = organizationMediaS3BucketKeysAll shouldBe empty
          } yield ()
      }

      "fail with an InternalServerError when the user does not belong to the organization on every endpoint" in withContext {
        context =>
          import context.*

          for {
            organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
              .copy(logoImageAsset = None)

            _ <- postgresClient.executeQuery(
              organizationManagementQueries.insertOrganizationDetailsRow(organizationDetailsRow)
            )

            onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
            userDetailsRow = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

            _ <- postgresClient.executeQuery(userDetailsQueries.insertUserDetails(userDetailsRow))

            accessJwt <- jwtService.generateAccessToken(userDetailsRow.userID)

            organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
            organizationLogoImageBytes <- ZStream
              .fromResource(
                s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
              )
              .runCollect

            responses <- ZIO.collectAllPar(
              List(
                gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.InternalServerError](
                  Some(organizationDetailsRow.organizationID),
                  Some(organizationLogoImageOriginalFileName),
                  organizationLogoImageBytes,
                  Some(accessJwt.accessToken),
                )
              )
            )

            _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.InternalServerError)
            _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.InternalServerError()))

            organizationDetailsRowsAll <- postgresClient.executeQuery(
              organizationManagementQueries.getAllOrganizationDetailsRowsTesting
            )

            _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

            organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

            _ = organizationMediaS3BucketKeysAll shouldBe empty
          } yield ()
      }

      "fail with a Forbidden when the organization is archived on every endpoint" in withContext { context =>
        import context.*

        for {
          organizationDetailsRow = arbitrarySample[OrganizationDetailsRow]
            .copy(logoImageAsset = None, isArchived = true)

          onboardStage <- Random.shuffle(OnboardStage.completedStages).map(_.head)
          userDetailsRowOwner = arbitrarySample[UserDetailsRow].copy(onboardStage = onboardStage)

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

          accessJwtOwner <- jwtService.generateAccessToken(userDetailsRowOwner.userID)

          organizationLogoImageOriginalFileName = ImageOriginalFileName.assume("image-1.jpeg")
          organizationLogoImageBytes <- ZStream
            .fromResource(
              s"assets-test/OrganizationManagementFileApiSpec/${organizationLogoImageOriginalFileName.value}"
            )
            .runCollect

          responses <- ZIO.collectAllPar(
            List(
              gatewayClient.organizationManagementFileUploadImageLogoPost[smithy.Forbidden](
                Some(organizationDetailsRow.organizationID),
                Some(organizationLogoImageOriginalFileName),
                organizationLogoImageBytes,
                Some(accessJwtOwner.accessToken),
              )
            )
          )

          _ = responses.map(_.code) shouldBe List.fill(1)(StatusCode.Forbidden)
          _ = responses.map(_.body.left.toOption) shouldBe List.fill(1)(Some(smithy.Forbidden()))

          organizationDetailsRowsAll <- postgresClient.executeQuery(
            organizationManagementQueries.getAllOrganizationDetailsRowsTesting
          )

          _ = organizationDetailsRowsAll shouldBe List(organizationDetailsRow)

          organizationMediaS3BucketKeysAll <- s3TestClient.listObjectKeys(organizationMediaBucket)

          _ = organizationMediaS3BucketKeysAll shouldBe empty
        } yield ()
      }
    }
  }
}
