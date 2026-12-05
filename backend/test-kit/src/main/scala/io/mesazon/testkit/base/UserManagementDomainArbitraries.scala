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

  given arbUserManagementUserPhoneNumberVerifyPutRequest: Arbitrary[UserManagementUserPhoneNumberVerifyPutRequest] =
    Arbitrary(
      Gen.resultOf(UserManagementUserPhoneNumberVerifyPutRequest.apply)
    )

  given arbUserManagementUserArchiveVerifyPutRequest: Arbitrary[UserManagementUserArchiveVerifyPutRequest] =
    Arbitrary(
      Gen.resultOf(UserManagementUserArchiveVerifyPutRequest.apply)
    )

  given arbUserManagementUserPasswordPutRequest: Arbitrary[UserManagementUserPasswordPutRequest] =
    Arbitrary(
      Gen.resultOf(UserManagementUserPasswordPutRequest.apply)
    )
}
