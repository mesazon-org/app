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

  given arbUserManagementUserPhoneNumberChangePutRequestSmithy
      : Arbitrary[smithy.UserManagementUserPhoneNumberChangePutRequest] = Arbitrary(
    Arbitrary
      .arbitrary[UserManagementUserPhoneNumberChangePutRequest]
      .map(_.transformInto[smithy.UserManagementUserPhoneNumberChangePutRequest])
  )

  given arbUserManagementUserPhoneNumberChangeConfirmPutRequestSmithy
      : Arbitrary[smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest] = Arbitrary(
    Arbitrary
      .arbitrary[UserManagementUserPhoneNumberChangeConfirmPutRequest]
      .map(_.transformInto[smithy.UserManagementUserPhoneNumberChangeConfirmPutRequest])
  )
}
