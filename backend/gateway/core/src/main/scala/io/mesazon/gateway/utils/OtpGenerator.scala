package io.mesazon.gateway.utils

import io.mesazon.domain.gateway.*
import zio.*

import java.security.SecureRandom

trait OtpGenerator {
  def generateOtp: UIO[Otp]
}

object OtpGenerator {

  private final class OtpGeneratorImpl(secureRandom: Random) extends OtpGenerator {
    private inline val minInclusiveCharPerEach = 2
    private inline val maxExclusiveCharPerEach = 5
    private inline val maxChars                = 6
    private inline val letters                 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private inline val digits                  = "0123456789"

    override def generateOtp: UIO[Otp] = (for {
      randomLetters <- secureRandom.nextIntBetween(minInclusiveCharPerEach, maxExclusiveCharPerEach)
      randomDigits = maxChars - randomLetters
      shuffledLetters <- secureRandom.shuffle(letters.toList)
      shuffledDigits  <- secureRandom.shuffle(digits.toList)
      lettersAndDigits = shuffledLetters.take(randomLetters) ++ shuffledDigits.take(randomDigits)
      shuffledLettersAndDigits <- secureRandom.shuffle(lettersAndDigits)
      otp                      <- ZIO.attempt(Otp.applyUnsafe(shuffledLettersAndDigits.mkString))
    } yield otp).orDie
  }

  def observed(otpGenerator: OtpGenerator): OtpGenerator = otpGenerator

  val live = ZLayer.succeed(new OtpGeneratorImpl(Random.RandomScala(new scala.util.Random(new SecureRandom())))) >>>
    ZLayer.fromFunction(observed)
}
