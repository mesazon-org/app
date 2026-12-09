package io.mesazon.domain.gateway

import cats.kernel.Order

enum Weekday {
  case Monday
  case Tuesday
  case Wednesday
  case Thursday
  case Friday
  case Saturday
  case Sunday
}

object Weekday {
  given Order[Weekday] = Order.by(_.ordinal)
}
