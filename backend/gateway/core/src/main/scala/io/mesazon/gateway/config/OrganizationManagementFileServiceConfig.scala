package io.mesazon.gateway.config

case class OrganizationManagementFileServiceConfig(
    uploadOrganizationLogoImageFileBytesMax: Long
)

object OrganizationManagementFileServiceConfig {

  val live = deriveConfigLayer[OrganizationManagementFileServiceConfig]("organization-management-file-service")
}
