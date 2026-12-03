"""Ride-hailing connectors. Guides written from driving each app on 2026-11-20."""

from .base import Connector, PopupRule

_RIDE_QUOTE_COMMON = """\
Goal: read every ride option's fare for the destination, then report_quotes. NEVER book.
- Pickup = current location unless the user said otherwise.
- After picking the destination wait until real fares appear (rows with ₹ amounts), scroll the option list to the end
  so you see every category, and report each option exactly as shown (keep ranges like "₹203-₹208" as text).
- Record promotions: a struck-through / "on promotion from" price is original_price; note surge banners.
- Leave the app on the fare screen; the system backs out for you.
"""

UBER = Connector(
    id="uber",
    name="Uber",
    category="ride",
    packages=("com.ubercab",),
    aliases=("uber",),
    guide="""\
Uber: Home has a "Where to?" bar near the top. Typing a destination shows suggestions; tap the right one.
Fares then appear as rows whose description reads like "Go Sedan,Fare ₹218.01,Estimated drop-off: 18:24, driver is
6 minutes away" (a leading "selected," just means highlighted). Promotions read "Fare ₹267.30,On promotion from ₹282.30".
A "Fares higher than usual" banner means surge. Do NOT tap the route button at the top ("<pickup> to <drop>"): it
reopens the trip editor and loops. "Choose <ride>" starts the booking flow (next screen requests the ride) - never tap
it unless the user approved booking. Airports may auto-pick an "Uber Drop off point"; that's fine.""",
    workflows={"ride_quote": _RIDE_QUOTE_COMMON + "- Uber: ignore Rentals, Parcel and Intercity rows; they are not point-to-point rides.\n"},
    popups=(PopupRule("Uber post-ride rating/tip sheet", must_contain=("rate your trip",), press=("skip",)),),
    hard_words=("choose", "confirm pickup"),
)

OLA = Connector(
    id="ola",
    name="Ola",
    category="ride",
    packages=("com.olacabs.customer",),
    aliases=("ola", "ola cabs"),
    guide="""\
Ola: Home shows "Where are you going?" (tap it; an "Enter destination" field gets focus) plus recent places.
After choosing a suggestion, the fare list shows rows like "Auto ₹202 1 min Drop by 5:55 PM", "Mini ₹291", "Prime SUV
₹478", and a "Book Any • ₹291 - ₹390" button at the bottom (that button BOOKS - never tap it). Payment method is shown
above the button.""",
    workflows={"ride_quote": _RIDE_QUOTE_COMMON + "- Ola: \"Book Any\" is a range across categories; report it as its own option. Ignore Parcel, Rentals,\n"
                                                    "  Outstation and Hourly rows.\n"},
)

RAPIDO = Connector(
    id="rapido",
    name="Rapido",
    category="ride",
    packages=("com.rapido.passenger",),
    aliases=("rapido",),
    guide="""\
Rapido: Home has a "Where do you want to go?" button and recent places. After choosing a suggestion, fares take
2-3 s to load ("Estimated fare Not selected" means still loading - wait). Each row's description reads like
"Bike ride. Estimated fare ₹175in 3 mins" or "Auto ride. Estimated fare ranges from ₹203 to ₹208in 3 mins". The list
scrolls: Bike, Scooty, Auto, Auto Priority, Cab Economy, Cab Sedan, Cab Premium, Cab XL. "Offers" (bottom) opens
coins & coupons - you may open it to read offers, but don't apply anything. "Double tap to book ..." BOOKS - never tap.""",
    workflows={"ride_quote": _RIDE_QUOTE_COMMON + "- Rapido: the offers entry may be labelled \"Offers\" or \"Promos\". If tapping it is blocked (it shares a\n"
                                                       "  button with \"Bargain and Book\"), skip it and say offers were not checked.\n"},
)

CONNECTORS = (UBER, OLA, RAPIDO)
