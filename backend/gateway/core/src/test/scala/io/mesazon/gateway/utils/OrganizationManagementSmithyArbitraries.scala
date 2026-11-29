package io.mesazon.gateway.utils

import io.github.iltotore.iron.chimney.given
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.smithy
import io.mesazon.gateway.transform.given
import io.mesazon.testkit.base.*
import io.scalaland.chimney.dsl.*
import org.scalacheck.*

trait OrganizationManagementSmithyArbitraries
    extends OrganizationManagementDomainArbitraries,
      IronRefinedTypeTransformer {

  given arbOrganizationManagementOrganizationPostRequestSmithy
      : Arbitrary[smithy.OrganizationManagementOrganizationPostRequest] = Arbitrary(
    Arbitrary
      .arbitrary[OrganizationManagementOrganizationPostRequest]
      .map(_.transformInto[smithy.OrganizationManagementOrganizationPostRequest])
  )

  given arbOrganizationManagementOrganizationPutRequestSmithy
      : Arbitrary[smithy.OrganizationManagementOrganizationPutRequest] = Arbitrary(
    Arbitrary
      .arbitrary[OrganizationManagementOrganizationPutRequest]
      .map(_.transformInto[smithy.OrganizationManagementOrganizationPutRequest])
  )

  given arbOrganizationManagementOrganizationUniquenessGetInputSmithy
      : Arbitrary[smithy.OrganizationManagementOrganizationUniquenessGetInput] = Arbitrary(
    for {
      organizationID                                         <- Arbitrary.arbitrary[OrganizationID]
      organizationManagementOrganizationUniquenessGetRequest <-
        Arbitrary.arbitrary[OrganizationManagementOrganizationUniquenessGetRequest]
    } yield smithy.OrganizationManagementOrganizationUniquenessGetInput(
      organizationID = organizationID.value,
      slug = Some(organizationManagementOrganizationUniquenessGetRequest.slug.value),
    )
  )

  given arbOrganizationManagementPublicOrganizationUniquenessGetInputSmithy
      : Arbitrary[smithy.OrganizationManagementPublicOrganizationUniquenessGetInput] = Arbitrary(
    Arbitrary
      .arbitrary[OrganizationManagementPublicOrganizationUniquenessGetRequest]
      .map(organizationManagementPublicOrganizationUniquenessGetRequest =>
        smithy.OrganizationManagementPublicOrganizationUniquenessGetInput(
          slug = Some(organizationManagementPublicOrganizationUniquenessGetRequest.slug.value)
        )
      )
  )
}
