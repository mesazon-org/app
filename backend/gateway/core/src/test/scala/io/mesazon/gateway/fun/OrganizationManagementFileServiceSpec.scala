package io.mesazon.gateway.fun

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.clients.*
import io.mesazon.gateway.config.OrganizationManagementFileServiceConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.service.*
import io.mesazon.gateway.utils.*
import io.mesazon.testkit.base.ZWordSpecBase
import zio.*
import zio.stream.ZStream

import java.nio.file.Files

class OrganizationManagementFileServiceSpec
    extends ZWordSpecBase,
      SmithyArbitraries,
      TokenArbitraries,
      RepositoryArbitraries {

  "OrganizationManagementFileService" when {
    "uploadImageLogo" should {
      "successfully scan, normalize, upload and persist the organization logo" in withContext { context =>
        import context.*

        for {
          organizationID                        = arbitrarySample[OrganizationID]
          organizationLogoImageOriginalFileName = arbitrarySample[ImageOriginalFileName]
          organizationLogoImageByteStream       =
            ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")

          originalByteStream =
            ImageOriginalByteStream(
              ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")
            )
          normalizedByteStream =
            ImageNormalizedByteStream(
              ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-2.webp")
            )
          normalizeResult: NormalizeResult =
            (imageOriginalByteStream = originalByteStream, imageNormalizedByteStream = normalizedByteStream)

          organizationLogoImageOriginalS3BucketKey   = arbitrarySample[ImageOriginalS3BucketKey]
          organizationLogoImageNormalizedS3BucketKey = arbitrarySample[ImageNormalizedS3BucketKey]
          uploadedImageResult: S3ClientOrganizationMedia.UploadedImageResult =
            (
              imageOriginalS3BucketKey = organizationLogoImageOriginalS3BucketKey,
              imageNormalizedS3BucketKey = organizationLogoImageNormalizedS3BucketKey,
            )

          organizationLogoImageAsset = OrganizationLogoImageAsset.assume(
            ImageAsset(
              imageOriginalS3BucketKey = organizationLogoImageOriginalS3BucketKey,
              imageNormalizedS3BucketKey = organizationLogoImageNormalizedS3BucketKey,
              imageOriginalFileName = organizationLogoImageOriginalFileName,
            )
          )

          _ = inSequence(
            fileScannerMock.scan
              .expects(
                organizationLogoImageByteStream,
                organizationLogoImageOriginalFileName.value,
                SupportedMediaType.images,
                organizationManagementFileServiceConfig.uploadOrganizationLogoImageFileBytesMax,
              )
              .returns(
                ZIO.succeed(
                  (
                    fileScannedPath =
                      FileScannedPath(Files.createTempFile("organization-management-file-service-spec-", ".jpeg")),
                    supportedMediaType = SupportedMediaType.JPEG,
                    fileBytesSize = FileBytesSize.assume(1L),
                  )
                )
              )
              .once(),
            imageProcessingMock.normalize
              .expects(*, SupportedMediaType.images)
              .returns(ZIO.succeed(normalizeResult))
              .once(),
            s3ClientOrganizationMediaMock.uploadImageOrganizationLogo
              .expects(organizationID, originalByteStream, normalizedByteStream)
              .returningZIO(uploadedImageResult)
              .once(),
            organizationManagementRepositoryMock.updateOrganization
              .expects(
                organizationID,
                Some(OrganizationStage.LogoProvided),
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                Some(organizationLogoImageAsset),
                Nil,
                Nil,
              )
              .returningZIOUnit
              .once(),
          )

          response <- organizationManagementFileService
            .uploadImageLogo(
              organizationID = organizationID,
              organizationLogoImageOriginalFileName = organizationLogoImageOriginalFileName,
              organizationLogoImageByteStream = organizationLogoImageByteStream,
            )
            .either

          _ = response shouldBe Right(())
        } yield ()
      }

      "fail and stop the pipeline when scanning the organization logo fails" in withContext { context =>
        import context.*

        for {
          organizationID                        = arbitrarySample[OrganizationID]
          organizationLogoImageOriginalFileName = arbitrarySample[ImageOriginalFileName]
          organizationLogoImageByteStream       =
            ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")

          scanError = ServiceError.InternalServerError.UnexpectedError("Failed to scan organization logo")

          _ = inSequence(
            fileScannerMock.scan
              .expects(
                organizationLogoImageByteStream,
                organizationLogoImageOriginalFileName.value,
                SupportedMediaType.images,
                organizationManagementFileServiceConfig.uploadOrganizationLogoImageFileBytesMax,
              )
              .returns(ZIO.fail(scanError))
              .once()
          )

          uploadImageLogoResult <- organizationManagementFileService
            .uploadImageLogo(
              organizationID = organizationID,
              organizationLogoImageOriginalFileName = organizationLogoImageOriginalFileName,
              organizationLogoImageByteStream = organizationLogoImageByteStream,
            )
            .either
          serviceError = uploadImageLogoResult.left.value

          _ = serviceError shouldBe scanError
        } yield ()
      }

      "fail and stop the pipeline when normalizing the organization logo fails" in withContext { context =>
        import context.*

        for {
          organizationID                        = arbitrarySample[OrganizationID]
          organizationLogoImageOriginalFileName = arbitrarySample[ImageOriginalFileName]
          organizationLogoImageByteStream       =
            ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")

          normalizeError = ServiceError.InternalServerError.UnexpectedError("Failed to normalize organization logo")

          _ = inSequence(
            fileScannerMock.scan
              .expects(
                organizationLogoImageByteStream,
                organizationLogoImageOriginalFileName.value,
                SupportedMediaType.images,
                organizationManagementFileServiceConfig.uploadOrganizationLogoImageFileBytesMax,
              )
              .returns(
                ZIO.succeed(
                  (
                    fileScannedPath =
                      FileScannedPath(Files.createTempFile("organization-management-file-service-spec-", ".jpeg")),
                    supportedMediaType = SupportedMediaType.JPEG,
                    fileBytesSize = FileBytesSize.assume(1L),
                  )
                )
              )
              .once(),
            imageProcessingMock.normalize
              .expects(*, SupportedMediaType.images)
              .returns(ZIO.fail(normalizeError))
              .once(),
          )

          uploadImageLogoResult <- organizationManagementFileService
            .uploadImageLogo(
              organizationID = organizationID,
              organizationLogoImageOriginalFileName = organizationLogoImageOriginalFileName,
              organizationLogoImageByteStream = organizationLogoImageByteStream,
            )
            .either
          serviceError = uploadImageLogoResult.left.value

          _ = serviceError shouldBe normalizeError
        } yield ()
      }

      "fail and stop the pipeline when uploading the organization logo to S3 fails" in withContext { context =>
        import context.*

        for {
          organizationID                        = arbitrarySample[OrganizationID]
          organizationLogoImageOriginalFileName = arbitrarySample[ImageOriginalFileName]
          organizationLogoImageByteStream       =
            ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")

          originalByteStream =
            ImageOriginalByteStream(
              ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")
            )
          normalizedByteStream =
            ImageNormalizedByteStream(
              ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-2.webp")
            )
          normalizeResult: NormalizeResult =
            (imageOriginalByteStream = originalByteStream, imageNormalizedByteStream = normalizedByteStream)

          uploadError = ServiceError.InternalServerError.UnexpectedError("Failed to upload organization logo to S3")

          _ = inSequence(
            fileScannerMock.scan
              .expects(
                organizationLogoImageByteStream,
                organizationLogoImageOriginalFileName.value,
                SupportedMediaType.images,
                organizationManagementFileServiceConfig.uploadOrganizationLogoImageFileBytesMax,
              )
              .returns(
                ZIO.succeed(
                  (
                    fileScannedPath =
                      FileScannedPath(Files.createTempFile("organization-management-file-service-spec-", ".jpeg")),
                    supportedMediaType = SupportedMediaType.JPEG,
                    fileBytesSize = FileBytesSize.assume(1L),
                  )
                )
              )
              .once(),
            imageProcessingMock.normalize
              .expects(*, SupportedMediaType.images)
              .returns(ZIO.succeed(normalizeResult))
              .once(),
            s3ClientOrganizationMediaMock.uploadImageOrganizationLogo
              .expects(organizationID, originalByteStream, normalizedByteStream)
              .failingZIO(uploadError)
              .once(),
          )

          uploadImageLogoResult <- organizationManagementFileService
            .uploadImageLogo(
              organizationID = organizationID,
              organizationLogoImageOriginalFileName = organizationLogoImageOriginalFileName,
              organizationLogoImageByteStream = organizationLogoImageByteStream,
            )
            .either
          serviceError = uploadImageLogoResult.left.value

          _ = serviceError shouldBe uploadError
        } yield ()
      }

      "fail when persisting the organization logo details fails" in withContext { context =>
        import context.*

        for {
          organizationID                        = arbitrarySample[OrganizationID]
          organizationLogoImageOriginalFileName = arbitrarySample[ImageOriginalFileName]
          organizationLogoImageByteStream       =
            ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")

          originalByteStream =
            ImageOriginalByteStream(
              ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-1.jpeg")
            )
          normalizedByteStream =
            ImageNormalizedByteStream(
              ZStream.fromResource("assets-test/OrganizationManagementFileServiceSpec/image-2.webp")
            )
          normalizeResult: NormalizeResult =
            (imageOriginalByteStream = originalByteStream, imageNormalizedByteStream = normalizedByteStream)

          organizationLogoImageOriginalS3BucketKey   = arbitrarySample[ImageOriginalS3BucketKey]
          organizationLogoImageNormalizedS3BucketKey = arbitrarySample[ImageNormalizedS3BucketKey]
          uploadedImageResult: S3ClientOrganizationMedia.UploadedImageResult =
            (
              imageOriginalS3BucketKey = organizationLogoImageOriginalS3BucketKey,
              imageNormalizedS3BucketKey = organizationLogoImageNormalizedS3BucketKey,
            )

          organizationLogoImageAsset = OrganizationLogoImageAsset.assume(
            ImageAsset(
              imageOriginalS3BucketKey = organizationLogoImageOriginalS3BucketKey,
              imageNormalizedS3BucketKey = organizationLogoImageNormalizedS3BucketKey,
              imageOriginalFileName = organizationLogoImageOriginalFileName,
            )
          )

          updateError = ServiceError.InternalServerError.UnexpectedError("Failed to persist organization logo")

          _ = inSequence(
            fileScannerMock.scan
              .expects(
                organizationLogoImageByteStream,
                organizationLogoImageOriginalFileName.value,
                SupportedMediaType.images,
                organizationManagementFileServiceConfig.uploadOrganizationLogoImageFileBytesMax,
              )
              .returns(
                ZIO.succeed(
                  (
                    fileScannedPath =
                      FileScannedPath(Files.createTempFile("organization-management-file-service-spec-", ".jpeg")),
                    supportedMediaType = SupportedMediaType.JPEG,
                    fileBytesSize = FileBytesSize.assume(1L),
                  )
                )
              )
              .once(),
            imageProcessingMock.normalize
              .expects(*, SupportedMediaType.images)
              .returns(ZIO.succeed(normalizeResult))
              .once(),
            s3ClientOrganizationMediaMock.uploadImageOrganizationLogo
              .expects(organizationID, originalByteStream, normalizedByteStream)
              .returningZIO(uploadedImageResult)
              .once(),
            organizationManagementRepositoryMock.updateOrganization
              .expects(
                organizationID,
                Some(OrganizationStage.LogoProvided),
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                None,
                Some(organizationLogoImageAsset),
                Nil,
                Nil,
              )
              .failingZIO(updateError)
              .once(),
          )

          uploadImageLogoResult <- organizationManagementFileService
            .uploadImageLogo(
              organizationID = organizationID,
              organizationLogoImageOriginalFileName = organizationLogoImageOriginalFileName,
              organizationLogoImageByteStream = organizationLogoImageByteStream,
            )
            .either
          serviceError = uploadImageLogoResult.left.value

          _ = serviceError shouldBe updateError
        } yield ()
      }
    }
  }

  private final case class Context(
      organizationManagementFileServiceConfig: OrganizationManagementFileServiceConfig,
      fileScannerMock: FileScanner,
      imageProcessingMock: ImageProcessing,
      organizationManagementRepositoryMock: OrganizationManagementRepository,
      s3ClientOrganizationMediaMock: S3ClientOrganizationMedia,
      organizationManagementFileService: OrganizationManagementFileService[ServiceTask],
  )

  private def withContext[A](f: Context => Task[A]): A =
    ZIO
      .serviceWithZIO[Context](f)
      .provide(
        ZLayer.fromFunction(Context.apply),
        ZLayer.succeed(
          OrganizationManagementFileServiceConfig(uploadOrganizationLogoImageFileBytesMax = 5L * 1024 * 1024)
        ),
        ZLayer.succeed(mock[FileScanner]),
        ZLayer.succeed(mock[ImageProcessing]),
        ZLayer.succeed(mock[OrganizationManagementRepository]),
        ZLayer.succeed(mock[S3ClientOrganizationMedia]),
        OrganizationManagementFileService.local,
      )
      .zioValue
}
