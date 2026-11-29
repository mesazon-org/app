package io.mesazon.gateway.repository.domain

import io.mesazon.domain.gateway.*

case class OrganizationAccessRow(
    onboardStage: OnboardStage,
    isArchived: Option[Boolean],
    userRole: Option[OrganizationUserRole],
)
