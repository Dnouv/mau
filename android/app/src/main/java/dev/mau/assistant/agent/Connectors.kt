package dev.mau.assistant.agent

/**
 * Per-app knowledge (ported 1:1 from the Python spike's mau/connectors, where every guide was written from
 * driving the app on a real phone). Add an app = add one Connector.
 */
data class PopupRule(
    val name: String,
    val mustContain: List<String> = emptyList(),
    val press: List<String> = emptyList(),
    val pressPrefix: List<String> = emptyList(),
    val mustHaveIds: List<String> = emptyList(),
)

data class Connector(
    val id: String,
    val name: String,
    val category: String,                 // ride | grocery
    val packages: List<String>,
    val aliases: List<String> = emptyList(),
    val guide: String = "",
    val workflows: Map<String, String> = emptyMap(),
    val popups: List<PopupRule> = emptyList(),
    val hardWords: List<String> = emptyList(),
    val verified: Boolean = true,
)

object Connectors {
    private const val RIDE_QUOTE = """Goal: read every ride option's fare for the destination, then report_quotes. NEVER book.
- Pickup = current location unless the user said otherwise.
- After picking the destination wait until real fares appear (rows with ₹ amounts), scroll the option list to the end
  so you see every category, and report each option exactly as shown (keep ranges like "₹203-₹208" as text).
- Record promotions: a struck-through / "on promotion from" price is original_price; note surge banners.
- Ignore Parcel, Rentals, Intercity, Outstation and Hourly options - they are not point-to-point rides.
"""
    private const val GROCERY_QUOTE = """Goal: find the best-priced listing of the product in THIS app and report it with report_quotes. NEVER place an order.
1. Search for the product. Use the app's sort (price low to high) if it has one.
2. Only count listings that match the request (same product type and pack size; if sizes differ, report unit_size).
3. Promotions: a struck-through price is original_price. A price that needs a condition (lock icon, "shop for ₹599",
   membership, bank card) is NOT the price - mention it in promo instead.
4. Report the best 1-3 matching listings with exact prices as shown.
"""
    private const val GROCERY_CART = """Cart check (the user wants the REAL payable difference incl. fees/discounts, and their cart left exactly as it was):
A. BEFORE adding anything open the cart and call report_cart(stage="before") with every line (name, qty) and the
   "To Pay"/total. If the cart is empty, report [] and "₹0". The user's existing items are theirs: never remove,
   decrease or clear them.
B. Add exactly ONE unit of your best listing IN THE REQUESTED PACK SIZE, open the cart, read the bill (item total,
   delivery/handling/small-cart fees, discounts, To Pay) and call report_cart(stage="with_item").
C. Restore: decrease/remove ONLY the unit you added. Re-read the cart and call report_cart(stage="after").
   Never tap checkout / place order / pay / apply coupon / clear cart.
"""

    val ALL: List<Connector> = listOf(
        Connector(
            "uber", "Uber", "ride", listOf("com.ubercab"), listOf("uber"),
            guide = """Uber: Home has a "Where to?" bar near the top. Typing a destination shows suggestions; tap the right one.
Fares then appear as rows whose description reads like "Go Sedan,Fare ₹218.01,Estimated drop-off: 18:24, driver is
6 minutes away" (a leading "selected," just means highlighted). Promotions read "Fare ₹267.30,On promotion from ₹282.30".
"Fares higher than usual" means surge. Do NOT tap the route button at the top ("<pickup> to <drop>"): it reopens the
trip editor and loops. "Choose <ride>" starts booking (next screen requests the ride) - never tap it without approval.""",
            workflows = mapOf("ride_quote" to RIDE_QUOTE),
            popups = listOf(PopupRule("Uber post-ride rating/tip sheet", mustContain = listOf("rate your trip"), press = listOf("skip"))),
            hardWords = listOf("choose", "confirm pickup"),
        ),
        Connector(
            "ola", "Ola", "ride", listOf("com.olacabs.customer"), listOf("ola", "ola cabs"),
            guide = """Ola: Home shows "Where are you going?" (tap it; an "Enter destination" field gets focus) plus recent places.
After choosing a suggestion the fare list shows rows like "Auto ₹202 1 min Drop by 5:55 PM", "Mini ₹291", and a
"Book Any • ₹291 - ₹390" button at the bottom (that button BOOKS - never tap it).""",
            workflows = mapOf("ride_quote" to RIDE_QUOTE + "- Ola: \"Book Any\" is a range across categories; report it as its own option.\n"),
        ),
        Connector(
            "rapido", "Rapido", "ride", listOf("com.rapido.passenger"), listOf("rapido"),
            guide = """Rapido: Home has a "Where do you want to go?" button and recent places. After choosing a suggestion fares take
2-3 s to load ("Estimated fare Not selected" = still loading, wait). Rows read like "Bike ride. Estimated fare ₹175in
3 mins" or "Auto ride. Estimated fare ranges from ₹203 to ₹208in 3 mins". The list scrolls: Bike, Scooty, Auto, Auto
Priority, Cab Economy, Cab Sedan, Cab Premium, Cab XL. The offers entry ("Offers"/"Promos") shares a button with
"Bargain and Book" - if tapping it is blocked, skip it and say offers were not checked. "Double tap to book" BOOKS.""",
            workflows = mapOf("ride_quote" to RIDE_QUOTE),
        ),
        Connector(
            "zepto", "Zepto", "grocery", listOf("com.zeptoconsumerapp"), listOf("zepto"),
            guide = """Zepto: search bar at the top. Product cards read "<name>, <pack size>, ..., Add to Cart" with an ADD button.
The floating "Cart <n>" button bottom-right is often MISSING from the element list - use tap_point (label "Cart").
No Cart button and a bar "Shop for ₹199 -> Unlock free delivery" = cart EMPTY. Cart page: lines with "Remove"
(= decrease by one) and "Add"; scroll for the bill: Item Total, Delivery Fee, Handling Fee, To Pay. Out-of-stock lines
are not payable. Never tap "Clear cart", "Apply" offers, or pay.""",
            workflows = mapOf("grocery_quote" to GROCERY_QUOTE, "grocery_cart" to GROCERY_CART),
            popups = listOf(PopupRule("Zepto address sheet (location off)", mustContain = listOf("location permission is off"), pressPrefix = listOf("address name is home"))),
            hardWords = listOf("click to pay", "proceed"),
        ),
        Connector(
            "instamart", "Swiggy Instamart", "grocery", listOf("in.swiggy.android"), listOf("instamart", "swiggy instamart", "swiggy"),
            guide = """Swiggy Instamart is inside the Swiggy app: make sure the "Instamart" tab at the top is selected (not Food).
Results are a grid: each card has a "+" ("add button"), pack-size chips, price with struck-through MRP, price per kg,
sometimes an "Ad" tag. A lock-icon price like "₹377 SHOP FOR ₹599" is conditional - not the real price. "Sort By" is at
the top of results. A cart bar appears at the bottom ONLY when the cart has items: no bar = cart EMPTY.""",
            workflows = mapOf("grocery_quote" to GROCERY_QUOTE, "grocery_cart" to GROCERY_CART),
            popups = listOf(PopupRule("Swiggy full-screen promo", press = listOf("cancel"), mustHaveIds = listOf("widget_image"))),
            hardWords = listOf("apply now", "proceed"),
        ),
        Connector(
            "amazon_now", "Amazon Now", "grocery", listOf("in.amazon.mShop.android.shopping"), listOf("amazon now", "amazon"),
            guide = """Amazon (Now = 10-minute delivery). Fastest entry: open_url("https://www.amazon.in/s?k=<query with + for spaces>"),
then tap "See All" next to "Delivery in 10 Mins" to enter Amazon Now. Amazon Now pages are a WEB VIEW: the element list
is empty, read prices from the screenshot and use tap_point with the visible label. Yellow "+" adds (becomes "- 1 +").
The Now cart is the "Delivery from Amazon Now" section of the bottom Cart tab, which also holds the user's other carts
(eBooks, Pharmacy) - never touch those; no such section = Now cart EMPTY. Never proceed to checkout.""",
            workflows = mapOf("grocery_quote" to GROCERY_QUOTE, "grocery_cart" to GROCERY_CART),
            hardWords = listOf("proceed", "place your order"),
        ),
        Connector(
            "duolingo", "Duolingo", "game", listOf("com.duolingo"), listOf("duolingo", "duolingo chess"),
            guide = """Duolingo Chess ("Play Chess" vs Oscar): the board is drawn as an image, so the element list has no pieces.
- Your pieces are at the BOTTOM. Dark pieces at the bottom = you play black (then file h is on the LEFT and rank 1 is at
  the TOP). Light = White, dark = Black. Shapes: king has a cross, queen a crown, rook a castle tower, bishop a pointed
  hat with a slit, knight a horse head, pawn small and round.
- Every turn: chess_board(you_play) to read the exact position from the labelled image, think, then
  chess_move(from, to, you_play). The tool waits for Oscar's reply. Castling = move the king two squares.
- Top bar: "+N/-N POINTS" is the material balance from your side; the timer is your clock - don't waste steps.
- Think like a strong player before every move: list checks, captures and threats for BOTH sides; never leave a piece
  hanging; with a material deficit look for tactics (forks, pins, skewers, discovered attacks, back-rank mates) and
  keep pieces active; trade only when it helps. Keep a FEN of the position in your reasoning and update it each move.
- If a move doesn't register (piece still on its square), re-read the board and retry. A promotion picker may appear:
  tap the queen. The game ends with a result screen - then finish with the result.""",
        ),
        Connector(
            "blinkit", "Blinkit", "grocery", listOf("com.grofers.customerapp"), listOf("blinkit", "grofers"),
            guide = "Blinkit: guide not yet verified on device - explore carefully, prefer the search bar at the top.",
            workflows = mapOf("grocery_quote" to GROCERY_QUOTE, "grocery_cart" to GROCERY_CART), verified = false,
        ),
    )

    val GLOBAL_POPUPS = listOf(PopupRule("tooltip", press = listOf("ok, got it!", "ok, got it", "got it", "got it!", "okay, got it")))

    fun get(idOrAlias: String): Connector? {
        val k = idOrAlias.trim().lowercase()
        return ALL.firstOrNull { k == it.id || k == it.name.lowercase() || k in it.aliases }
    }

    fun forPackage(pkg: String) = ALL.firstOrNull { pkg in it.packages }
    fun popupRules(pkg: String) = GLOBAL_POPUPS + ALL.filter { pkg in it.packages }.flatMap { it.popups }
    fun hardWords(pkg: String) = ALL.filter { pkg in it.packages }.flatMap { it.hardWords }
}
