package io.mesazon.gateway.repository.domain

import io.mesazon.domain.gateway.*

case class UserPhoneNumberChangeRow(
    userID: UserID,
    otpID: OtpID,
    otp: Otp,
    phoneNumber: PhoneNumber,
    createdAt: CreatedAt,
    updatedAt: UpdatedAt,
    expiresAt: ExpiresAt,
)
