package io.mesazon.gateway.unit.service

import io.mesazon.domain.gateway.*
import io.mesazon.gateway.service.*
import io.mesazon.testkit.base.ZWordSpecBase
import zio.*
import zio.test.{testEnvironment, Live, TestClock}

class ServiceSpec extends ZWordSpecBase {

  "withMinResponseTime" should {
    "complete a fast success only once the minimum response time has passed" in {
      (for {
        minResponseTime       = 3.seconds
        oneMillisecond        = 1.millis
        sleepRegistrationWait = 1.second
        responseValue         = "response"

        responseFiber <- withMinResponseTime(minResponseTime)(ZIO.succeed(responseValue)).fork

        _ <- Live.live(TestClock.sleeps.repeatUntil(_.nonEmpty).timeout(sleepRegistrationWait))
        _ <- TestClock.adjust(minResponseTime.minus(oneMillisecond))

        responseExitBeforeMinimumOpt <- responseFiber.poll

        _ <- TestClock.adjust(oneMillisecond)

        responseValueReturned <- responseFiber.join

        _ = responseExitBeforeMinimumOpt shouldBe None
        _ = responseValueReturned shouldBe responseValue
      } yield ()).provideLayer(testEnvironment).zioValue
    }

    "complete a fast failure only once the minimum response time has passed, keeping its error" in {
      (for {
        minResponseTime       = 3.seconds
        oneMillisecond        = 1.millis
        sleepRegistrationWait = 1.second
        serviceErrorExpected  = ServiceError.InternalServerError.UnexpectedError("Email client error")

        responseFiber <- withMinResponseTime(minResponseTime)(ZIO.fail(serviceErrorExpected)).either.fork

        _ <- Live.live(TestClock.sleeps.repeatUntil(_.nonEmpty).timeout(sleepRegistrationWait))
        _ <- TestClock.adjust(minResponseTime.minus(oneMillisecond))

        responseExitBeforeMinimumOpt <- responseFiber.poll

        _ <- TestClock.adjust(oneMillisecond)

        responseEither <- responseFiber.join

        _ = responseExitBeforeMinimumOpt shouldBe None
        _ = responseEither shouldBe Left(serviceErrorExpected)
      } yield ()).provideLayer(testEnvironment).zioValue
    }

    "add no sleep to an effect already slower than the minimum response time" in {
      (for {
        minResponseTime       = 3.seconds
        effectDuration        = 4.seconds
        sleepRegistrationWait = 1.second
        responseValue         = "response"

        responseFiber <- withMinResponseTime(minResponseTime)(ZIO.sleep(effectDuration).as(responseValue)).fork

        _ <- Live.live(TestClock.sleeps.repeatUntil(_.nonEmpty).timeout(sleepRegistrationWait))
        _ <- TestClock.adjust(effectDuration)

        responseValueReturnedOpt <- Live.live(responseFiber.join.timeout(sleepRegistrationWait))

        _ = responseValueReturnedOpt shouldBe Some(responseValue)
      } yield ()).provideLayer(testEnvironment).zioValue
    }
  }
}
