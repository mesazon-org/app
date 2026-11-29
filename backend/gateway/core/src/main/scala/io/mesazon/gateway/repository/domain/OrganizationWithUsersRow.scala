package io.mesazon.gateway.repository.domain

case class OrganizationWithUsersRow(
    organizationDetailsRow: OrganizationDetailsRow,
    organizationUserRows: List[OrganizationUserRow],
)
