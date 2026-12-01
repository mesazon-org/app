package io.mesazon.testkit.base

import io.mesazon.domain.gateway.*
import org.scalacheck.*

trait UserManagementDomainArbitraries extends GatewayArbitraries {

  given arbUserManagementUserPutRequest: Arbitrary[UserManagementUserPutRequest] = Arbitrary(
    Gen.resultOf(UserManagementUserPutRequest.apply)
  )

  given arbUserManagementUserPhoneNumberChangePutRequest: Arbitrary[UserManagementUserPhoneNumberChangePutRequest] =
    Arbitrary(
      Gen.resultOf(UserManagementUserPhoneNumberChangePutRequest.apply)
    )

  given arbUserManagementUserPhoneNumberChangeConfirmPutRequest
      : Arbitrary[UserManagementUserPhoneNumberChangeConfirmPutRequest] = Arbitrary(
    Gen.resultOf(UserManagementUserPhoneNumberChangeConfirmPutRequest.apply)
  )
}
