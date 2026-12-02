package io.mesazon.gateway.clients

import html.*
import io.mesazon.domain.gateway.*
import io.mesazon.gateway.config.EmailConfig
import jakarta.mail.Message.RecipientType
import org.simplejavamail.api.mailer.config.TransportStrategy
import org.simplejavamail.email.EmailBuilder
import org.simplejavamail.mailer.MailerBuilder
import org.simplejavamail.recipient.RecipientBuilder
import zio.*

import scala.util.chaining.scalaUtilChainingOps

trait EmailClient {
  def sendEmailVerificationEmail(
      email: Email,
      otp: Otp,
  ): IO[ServiceError, Unit]

  def sendWelcomeEmail(
      email: Email
  ): IO[ServiceError, Unit]

  def sendForgotPasswordEmail(
      email: Email,
      otp: Otp,
  ): IO[ServiceError, Unit]

  def sendPasswordChangeConfirmationEmail(
      email: Email
  ): IO[ServiceError, Unit]

  def sendOrganizationCreatedEmail(
      email: Email,
      organizationName: OrganizationName,
  ): IO[ServiceError, Unit]

  def sendUserArchiveOtpEmail(
      email: Email,
      otp: Otp,
  ): IO[ServiceError, Unit]

  def sendUserArchivedEmail(
      email: Email
  ): IO[ServiceError, Unit]
}

object EmailClient {

  private final class EmailClientImpl(emailConfig: EmailConfig) extends EmailClient {

    private val mailer =
      MailerBuilder
        .withSMTPServer(emailConfig.host, emailConfig.port, emailConfig.senderEmail, emailConfig.senderPassword)
        .pipe(builder =>
          if (emailConfig.enableTls) builder.withTransportStrategy(TransportStrategy.SMTP_TLS)
          else builder
        )
        .buildMailer()

    override def sendEmailVerificationEmail(
        email: Email,
        otp: Otp,
    ): IO[ServiceError, Unit] =
      ZIO
        .fromCompletableFuture(
          mailer.sendMail(
            EmailBuilder
              .startingBlank()
              .from(emailConfig.senderEmail)
              .withRecipients(
                new RecipientBuilder()
                  .withAddress(email.value)
                  .withType(RecipientType.TO)
                  .build()
              )
              .withSubject("Mesazon email verification")
              .withHTMLText(
                EmailVerificationHTML
                  .render(otp.value)
                  .toString()
              )
              .buildEmail()
          )
        )
        .unit
        .mapError(error =>
          ServiceError.InternalServerError.UnexpectedError("Failed to sendEmailVerificationEmail", Some(error))
        )

    override def sendWelcomeEmail(
        email: Email
    ): IO[ServiceError, Unit] =
      ZIO
        .fromCompletableFuture(
          mailer.sendMail(
            EmailBuilder
              .startingBlank()
              .from(emailConfig.senderEmail)
              .withRecipients(
                new RecipientBuilder()
                  .withAddress(email.value)
                  .withType(RecipientType.TO)
                  .build()
              )
              .withSubject("Welcome to Mesazon!")
              .withHTMLText(
                WelcomeHTML
                  .render()
                  .toString()
              )
              .buildEmail()
          )
        )
        .unit
        .mapError(error => ServiceError.InternalServerError.UnexpectedError("Failed to sendWelcomeEmail", Some(error)))

    override def sendForgotPasswordEmail(email: Email, otp: Otp): IO[ServiceError, Unit] =
      ZIO
        .fromCompletableFuture(
          mailer.sendMail(
            EmailBuilder
              .startingBlank()
              .from(emailConfig.senderEmail)
              .withRecipients(
                new RecipientBuilder()
                  .withAddress(email.value)
                  .withType(RecipientType.TO)
                  .build()
              )
              .withSubject("Mesazon password reset")
              .withHTMLText(
                ForgotPasswordHTML
                  .render(otp.value)
                  .toString()
              )
              .buildEmail()
          )
        )
        .unit
        .mapError(error =>
          ServiceError.InternalServerError.UnexpectedError("Failed to sendForgotPasswordEmail", Some(error))
        )

    override def sendPasswordChangeConfirmationEmail(email: Email): IO[ServiceError, Unit] =
      ZIO
        .fromCompletableFuture(
          mailer.sendMail(
            EmailBuilder
              .startingBlank()
              .from(emailConfig.senderEmail)
              .withRecipients(
                new RecipientBuilder()
                  .withAddress(email.value)
                  .withType(RecipientType.TO)
                  .build()
              )
              .withSubject("Mesazon password change confirmation")
              .withHTMLText(
                PasswordChangeConfirmationHTML
                  .render()
                  .toString()
              )
              .buildEmail()
          )
        )
        .unit
        .mapError(error =>
          ServiceError.InternalServerError.UnexpectedError("Failed to sendPasswordChangeConfirmationEmail", Some(error))
        )

    override def sendOrganizationCreatedEmail(
        email: Email,
        organizationName: OrganizationName,
    ): IO[ServiceError, Unit] =
      ZIO
        .fromCompletableFuture(
          mailer.sendMail(
            EmailBuilder
              .startingBlank()
              .from(emailConfig.senderEmail)
              .withRecipients(
                new RecipientBuilder()
                  .withAddress(email.value)
                  .withType(RecipientType.TO)
                  .build()
              )
              .withSubject("Your organization has been created!")
              .withHTMLText(
                OrganizationCreatedHTML
                  .render(organizationName.value)
                  .toString()
              )
              .buildEmail()
          )
        )
        .unit
        .mapError(error =>
          ServiceError.InternalServerError.UnexpectedError("Failed to sendOrganizationCreatedEmail", Some(error))
        )

    override def sendUserArchiveOtpEmail(email: Email, otp: Otp): IO[ServiceError, Unit] =
      ZIO
        .fromCompletableFuture(
          mailer.sendMail(
            EmailBuilder
              .startingBlank()
              .from(emailConfig.senderEmail)
              .withRecipients(
                new RecipientBuilder()
                  .withAddress(email.value)
                  .withType(RecipientType.TO)
                  .build()
              )
              .withSubject("Mesazon account deletion code")
              .withHTMLText(
                UserArchiveOtpHTML
                  .render(otp.value)
                  .toString()
              )
              .buildEmail()
          )
        )
        .unit
        .mapError(error =>
          ServiceError.InternalServerError.UnexpectedError("Failed to sendUserArchiveOtpEmail", Some(error))
        )

    override def sendUserArchivedEmail(email: Email): IO[ServiceError, Unit] =
      ZIO
        .fromCompletableFuture(
          mailer.sendMail(
            EmailBuilder
              .startingBlank()
              .from(emailConfig.senderEmail)
              .withRecipients(
                new RecipientBuilder()
                  .withAddress(email.value)
                  .withType(RecipientType.TO)
                  .build()
              )
              .withSubject("Mesazon account deletion confirmation")
              .withHTMLText(
                UserArchivedHTML
                  .render()
                  .toString()
              )
              .buildEmail()
          )
        )
        .unit
        .mapError(error =>
          ServiceError.InternalServerError.UnexpectedError("Failed to sendUserArchivedEmail", Some(error))
        )
  }

  val live = ZLayer.derive[EmailClientImpl].project[EmailClient](identity)
}
