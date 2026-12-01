package io.mesazon.gateway.config

case class RepositoryConfig(
    schema: String,
    userCredentialsTable: String = "",
    userActionAttemptTable: String = "",
    userDetailsTable: String = "",
    userOtpTable: String = "",
    userPhoneNumberChangeTable: String = "",
    userTokenTable: String = "",
    organizationDetailsTable: String = "",
    organizationUserTable: String = "",
    wahaUserTable: String = "",
    wahaUserActivityTable: String = "",
    wahaUserMessageTable: String = "",
    customerTable: String = "",
    customerBusinessContactTable: String = "",
    catalogueItemTable: String = "",
    catalogueItemVariantTable: String = "",
) {
  val allTableNames = List(
    userCredentialsTable,
    userActionAttemptTable,
    userDetailsTable,
    userOtpTable,
    userPhoneNumberChangeTable,
    userTokenTable,
    organizationDetailsTable,
    organizationUserTable,
    wahaUserTable,
    wahaUserActivityTable,
    wahaUserMessageTable,
    customerTable,
    customerBusinessContactTable,
    catalogueItemTable,
    catalogueItemVariantTable,
  ).filter(_.nonEmpty)
}

object RepositoryConfig {
  val live = deriveConfigLayer[RepositoryConfig]("repository")
}
