package io.mesazon.testkit.base

import io.mesazon.domain.gateway.*
import org.scalacheck.*

trait UserManagementDomainArbitraries extends GatewayArbitraries {

  given arbUserManagementUserPutRequest: Arbitrary[UserManagementUserPutRequest] = Arbitrary(
    Gen.resultOf(UserManagementUserPutRequest.apply)
  )

  given arbUserManagementUserPhoneNumberPutRequest: Arbitrary[UserManagementUserPhoneNumberPutRequest] =
    Arbitrary(
      Gen.resultOf(UserManagementUserPhoneNumberPutRequest.apply)
    )

  given arbUserManagementUserPhoneNumberConfirmPutRequest: Arbitrary[UserManagementUserPhoneNumberConfirmPutRequest] =
    Arbitrary(
      Gen.resultOf(UserManagementUserPhoneNumberConfirmPutRequest.apply)
    )
}
