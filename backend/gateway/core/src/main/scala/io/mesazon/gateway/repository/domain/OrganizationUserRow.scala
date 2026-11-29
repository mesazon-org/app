package io.mesazon.gateway.repository.domain

import io.mesazon.domain.gateway.*

case class OrganizationUserRow(
    organizationID: OrganizationID,
    organizationUserID: OrganizationUserID,
    userID: UserID,
    userRole: OrganizationUserRole,
    isArchived: Boolean,
    createdAt: CreatedAt,
    updatedAt: UpdatedAt,
)
