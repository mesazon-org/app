package io.mesazon.gateway.utils

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.smithy
import io.mesazon.testkit.base.*
import io.scalaland.chimney.dsl.*
import org.scalacheck.*

trait UserManagementSmithyArbitraries extends UserManagementDomainArbitraries, IronRefinedTypeTransformer {

  given arbUserManagementUserPutRequestSmithy: Arbitrary[smithy.UserManagementUserPutRequest] = Arbitrary(
    Arbitrary.arbitrary[UserManagementUserPutRequest].map(_.transformInto[smithy.UserManagementUserPutRequest])
  )

  given arbUserManagementUserPhoneNumberPutRequestSmithy: Arbitrary[smithy.UserManagementUserPhoneNumberPutRequest] =
    Arbitrary(
      Arbitrary
        .arbitrary[UserManagementUserPhoneNumberPutRequest]
        .map(_.transformInto[smithy.UserManagementUserPhoneNumberPutRequest])
    )

  given arbUserManagementUserPhoneNumberConfirmPutRequestSmithy
      : Arbitrary[smithy.UserManagementUserPhoneNumberConfirmPutRequest] = Arbitrary(
    Arbitrary
      .arbitrary[UserManagementUserPhoneNumberConfirmPutRequest]
      .map(_.transformInto[smithy.UserManagementUserPhoneNumberConfirmPutRequest])
  )
}
