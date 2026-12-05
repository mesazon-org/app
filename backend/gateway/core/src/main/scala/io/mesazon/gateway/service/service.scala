package io.mesazon.gateway.service

import io.mesazon.domain.gateway.*
import zio.*

import java.nio.charset.StandardCharsets
import java.util.UUID

type ServiceTask[A] = IO[ServiceError, A]

def verifyOnboardStage(
    userID: UserID,
    onboardStageUser: OnboardStage,
    onboardStagesAllowed: List[OnboardStage],
): IO[ServiceError.ForbiddenError.InvalidOnboardStage, Unit] =
  if (onboardStagesAllowed.contains(onboardStageUser)) ZIO.unit
  else
    ZIO.fail(
      ServiceError.ForbiddenError.InvalidOnboardStage(
        userID = userID,
        onboardStageUser = onboardStageUser,
        onboardStagesAllowed = onboardStagesAllowed,
      )
    )

def userIDFromEmail(email: Email): UserID =
  UserID(UUID.nameUUIDFromBytes(email.value.getBytes(StandardCharsets.UTF_8)))

def withMinResponseTime[R, E, A](minResponseTime: Duration)(effect: ZIO[R, E, A]): ZIO[R, E, A] =
  for {
    (elapsed, effectExit) <- effect.exit.timed
    _                     <- ZIO.sleep(minResponseTime.minus(elapsed)).when(elapsed < minResponseTime)
    response              <- effectExit
  } yield response

val DevOtp = "123QWE"

def verifyOtpInDev(otp: Otp, isDev: Boolean): Boolean = isDev && otp.value == DevOtp
