package io.mesazon.gateway.tapir

import io.circe.syntax.*
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.service.*
import sttp.apispec.openapi.Info
import sttp.apispec.openapi.circe.*
import sttp.capabilities.zio.*
import sttp.model.StatusCode
import sttp.tapir.CodecFormat
import sttp.tapir.codec.iron.given
import sttp.tapir.docs.openapi.*
import sttp.tapir.ztapir.*
import zio.*

object OrganizationManagementFileServiceEndpoints {

  private inline val FileNameHeader = "X-File-Name"

  private val organizationManagementFileUploadImageLogoPostEndpoint =
    securedEndpoint.post
      .in("organization-management" / "file" / "upload" / "image" / "logo")
      .in(header[ImageOriginalFileName](FileNameHeader))
      .in(streamBinaryBody(ZioStreams)(CodecFormat.OctetStream()))
      .out(statusCode(StatusCode.Ok))
      .errorOut(
        tapirServerErrorOut(
          NonEmptyChunk(
            TapirServerError.UnauthorizedError,
            TapirServerError.ForbiddenError,
            TapirServerError.BadRequestError,
            TapirServerError.InternalServerError,
          )
        )
      )
      .description(requiredOrganizationRolesDescription(OrganizationUserRole.adminRoles))

  private val docsEndpoint =
    endpoint.get
      .in("docs" / "specs" / s"${smithy4sDocsID.id.namespace}.${smithy4sDocsID.id.name}.json")
      .out(jsonBodyStringRaw)

  def allRoutesAndDocsEndpoints(
      enableDocs: Boolean
  ): ZIO[OrganizationManagementFileService[TapirTask] & AuthorizationService[TapirTask], Nothing, TapirEndpoints] =
    for {
      organizationManagementFileService <- ZIO.service[OrganizationManagementFileService[TapirTask]]
      authorizationService              <- ZIO.service[AuthorizationService[TapirTask]]
      streamEndpoints: List[ZServerEndpoint[Any, ZioStreams]] = List(
        organizationManagementFileUploadImageLogoPostEndpoint.zServerSecurityLogic {
          case (accessToken, organizationID) =>
            authorizationService
              .auth(
                accessToken = accessToken,
                requiresCompletedOnboardStage = true,
                organizationIDOpt = Some(organizationID),
                organizationUserRolesAllowedOpt = Some(OrganizationUserRole.adminRoles),
              )
              .as(organizationID)
        }
          .serverLogic(organizationID => {
            case (organizationLogoImageOriginalFileName, organizationLogoImageByteStream) =>
              organizationManagementFileService
                .uploadImageLogo(
                  organizationID,
                  organizationLogoImageOriginalFileName,
                  organizationLogoImageByteStream,
                )
          })
      )
      docsEndpointOpt: Option[ZServerEndpoint[Any, Any]] = Option.when(enableDocs)(
        docsEndpoint.zServerLogic(_ => ZIO.succeed(openApiDocs))
      )
    } yield (streamEndpoints, docsEndpointOpt)

  lazy val smithy4sDocsID = new smithy4s.HasId {
    override def id: smithy4s.ShapeId =
      smithy4s.ShapeId("io.mesazon.gateway.smithy", "OrganizationManagementFileService")
  }

  lazy val openApiDocs: String =
    OpenAPIDocsInterpreter()
      .toOpenAPI(
        List(organizationManagementFileUploadImageLogoPostEndpoint),
        Info(
          title = "OrganizationManagementFileService",
          version = "1.0",
          description = Some("**Required Onboard Stage:** COMPLETED"),
        ),
      )
      .asJson
      .deepDropNullValues
      .spaces2
}
