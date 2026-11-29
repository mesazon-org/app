package io.mesazon.gateway.service

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.HttpErrorHandler
import io.mesazon.gateway.clients.*
import io.mesazon.gateway.config.OrganizationManagementFileServiceConfig
import io.mesazon.gateway.repository.*
import io.mesazon.gateway.tapir.TapirTask
import io.mesazon.gateway.utils.*
import zio.*
import zio.stream.*

trait OrganizationManagementFileService[F[_]] {
  def uploadImageLogo(
      organizationID: OrganizationID,
      organizationLogoImageOriginalFileName: ImageOriginalFileName,
      organizationLogoImageByteStream: ZStream[Any, Throwable, Byte],
  ): F[Unit]
}

object OrganizationManagementFileService {

  private final class OrganizationManagementFileServiceImpl(
      organizationManagementFileServiceConfig: OrganizationManagementFileServiceConfig,
      organizationManagementRepository: OrganizationManagementRepository,
      fileScanner: FileScanner,
      imageProcessing: ImageProcessing,
      s3ClientOrganizationMedia: S3ClientOrganizationMedia,
  ) extends OrganizationManagementFileService[ServiceTask] {

    override def uploadImageLogo(
        organizationID: OrganizationID,
        organizationLogoImageOriginalFileName: ImageOriginalFileName,
        organizationLogoImageByteStream: ZStream[Any, Throwable, Byte],
    ): ServiceTask[Unit] = ZIO.scoped(for {
      organizationLogoImageScanOutput <- fileScanner.scan(
        organizationLogoImageByteStream,
        organizationLogoImageOriginalFileName.value,
        SupportedMediaType.images,
        organizationManagementFileServiceConfig.uploadOrganizationLogoImageFileBytesMax,
      )
      organizationLogoImageNormalizedResult <- imageProcessing.normalize(
        FileByteStreamScanned(ZStream.fromPath(organizationLogoImageScanOutput.fileScannedPath.value)),
        SupportedMediaType.images,
      )
      organizationLogoImageUploadedResult <-
        s3ClientOrganizationMedia
          .uploadImageOrganizationLogo(
            organizationID,
            organizationLogoImageNormalizedResult.imageOriginalByteStream,
            organizationLogoImageNormalizedResult.imageNormalizedByteStream,
          )
      imageAsset = ImageAsset(
        imageOriginalS3BucketKey = organizationLogoImageUploadedResult.imageOriginalS3BucketKey,
        imageNormalizedS3BucketKey = organizationLogoImageUploadedResult.imageNormalizedS3BucketKey,
        imageOriginalFileName = organizationLogoImageOriginalFileName,
      )
      organizationLogoImageAsset <- ZIO
        .fromEither(OrganizationLogoImageAsset.either(imageAsset))
        .mapError(e =>
          ServiceError.InternalServerError.UnexpectedError(
            s"Failed to construct OrganizationLogoImageAsset: [$e]"
          )
        )
      _ <- organizationManagementRepository
        .updateOrganization(
          organizationID = organizationID,
          organizationStageOptUpdate = Some(OrganizationStage.LogoProvided),
          logoImageAssetOptUpdate = Some(organizationLogoImageAsset),
          organizationUserUpdateInputs = Nil,
          organizationUserArchiveInputs = Nil,
        )
    } yield ())
  }

  def observed(service: OrganizationManagementFileService[ServiceTask]): OrganizationManagementFileService[TapirTask] =
    new OrganizationManagementFileService[TapirTask] {
      override def uploadImageLogo(
          organizationID: OrganizationID,
          organizationLogoImageOriginalFileName: ImageOriginalFileName,
          organizationLogoImageByteStream: ZStream[Any, Throwable, Byte],
      ): TapirTask[Unit] =
        HttpErrorHandler.errorResponseHandlerTapir(
          service
            .uploadImageLogo(
              organizationID,
              organizationLogoImageOriginalFileName,
              organizationLogoImageByteStream,
            )
        )
    }

  val local = ZLayer
    .derive[OrganizationManagementFileServiceImpl]
    .project[OrganizationManagementFileService[ServiceTask]](identity)

  val live = local >>> ZLayer.fromFunction(observed)
}
