package io.mesazon.gateway.unit.utils

import io.mesazon.gateway.utils.*
import io.mesazon.testkit.base.ZWordSpecBase
import zio.*

class OtpGeneratorSpec extends ZWordSpecBase {

  "OtpGenerator" should {
    "generate a valid Otp" in {
      val otpUtil = ZIO
        .service[OtpGenerator]
        .provide(OtpGenerator.live)
        .zioValue

      val otp = otpUtil.generateOtp.zioValue

      assert(otp.value.length == 6, s"Expected Otp length to be 6, but got ${otp.value.length}")
      assert(
        otp.value.forall(c => c.isDigit || c.isUpper),
        s"Expected Otp to contain only uppercase letters and digits, but got ${otp.value}",
      )
    }

    "generate passcodes from its own secure random source, never from ZIO's seedable default Random" in {
      val otpGenerator = ZIO
        .service[OtpGenerator]
        .provide(OtpGenerator.live)
        .zioValue

      val randomSeed = 42L

      val otpFirst =
        ZIO.withRandom(Random.RandomScala(new scala.util.Random(randomSeed)))(otpGenerator.generateOtp).zioValue
      val otpSecond =
        ZIO.withRandom(Random.RandomScala(new scala.util.Random(randomSeed)))(otpGenerator.generateOtp).zioValue

      otpFirst shouldNot equal(otpSecond)
    }
  }
}
