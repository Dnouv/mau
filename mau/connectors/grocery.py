"""Quick-commerce connectors. Guides written from driving each app on 2026-11-20."""

from .base import Connector, PopupRule

GROCERY_QUOTE_COMMON = """\
Goal: find the best-priced listing of the product in THIS app and report it with report_quotes. NEVER place an order.
1. Search for the product. Use the app's sort (price low to high) if it has one.
2. Only count listings that match the request (same product type and pack size; if sizes differ, report unit_size so
   the system can compute price per kg/litre). Skip "Ad"/"Sponsored" tags only if a cheaper real match exists - ads are
   valid listings too.
3. Promotions: a struck-through price is original_price. A price that needs a condition (lock icon, "shop for ₹599",
   membership, bank card) is NOT the price - mention it in promo instead.
4. Report the best 1-3 matching listings with exact prices as shown.
"""

GROCERY_CART_CHECK = """\
Cart check (the user wants the REAL payable difference incl. fees/discounts, and their cart left exactly as it was):
A. BEFORE adding anything open the cart and call report_cart(stage="before") with every line (name, qty) and the
   "To Pay"/total amount. If the cart is empty, report an empty list and to_pay 0. The user's existing items are theirs:
   never remove, decrease or clear them.
B. Add exactly ONE unit of your best listing IN THE REQUESTED PACK SIZE (not a bigger pack that is cheaper per kg), open the cart, read the bill (item total, delivery/handling/small-cart
   fees, auto-applied discounts, To Pay) and call report_cart(stage="with_item") with the lines and to_pay.
C. Restore: decrease/remove ONLY the unit you added (one tap on its "-"/"Remove"). Re-read the cart and call
   report_cart(stage="after"). It must match "before". Never tap checkout / place order / pay / apply coupon.
"""

ZEPTO = Connector(
    id="zepto",
    name="Zepto",
    category="grocery",
    packages=("com.zeptoconsumerapp",),
    aliases=("zepto",),
    guide="""\
Zepto: search bar at the top (shows "Search"). Product cards' descriptions read like "<name>, <pack size>, ..., Add to
Cart" with an ADD button. The floating "Cart <n>" button bottom-right is often MISSING from the element list - use the
screenshot and tap_point (label "Cart"). No Cart button and a bar saying "Shop for ₹199 -> Unlock free delivery" means
the cart is EMPTY. Out-of-stock lines ("1 item is out of stock") are not payable - list them with qty but they are not
in To Pay. Never tap "Clear cart". Cart page: lines with "Remove" (= decrease by one) and "Add" (= increase) next
to each item; scroll for the bill: Item Total, Delivery Fee (free above a threshold), Handling Fee, To Pay.
"Apply" buttons there are payment/coupon offers - don't tap. Never tap the pay / place-order button.""",
    workflows={"grocery_quote": GROCERY_QUOTE_COMMON, "grocery_cart": GROCERY_CART_CHECK},
    popups=(
        # "Location permission is off" sheet: pick the saved address already shown in the header; never grant location.
        PopupRule("Zepto address sheet (location off)", must_contain=("location permission is off",),
                  press_prefix=("address name is home",)),
    ),
    hard_words=("click to pay", "proceed"),
)

INSTAMART = Connector(
    id="instamart",
    name="Swiggy Instamart",
    category="grocery",
    packages=("in.swiggy.android",),
    aliases=("instamart", "swiggy instamart", "swiggy"),
    guide="""\
Swiggy Instamart lives inside the Swiggy app: make sure the "Instamart" tab at the top is selected (not Food).
Search bar below the tabs. Results are a grid: each card has a "+" ("add button"), pack-size chips (1 kg, 2 x 1 kg),
price with struck-through MRP, price per kg, and sometimes an "Ad" tag. A lock icon price like "₹377 SHOP FOR ₹599"
is conditional - not the real price. "Sort By" and filters are at the top of results. A cart bar appears at the bottom
ONLY when the cart has items: if there is no cart bar, the Instamart cart is EMPTY - report_cart(before, [], "₹0")
right away, don't go looking for it. After adding, use that bar to open the cart; each line has "-"/"+" steppers.
Free delivery threshold is shown in a banner (e.g. "FREE DELIVERY on orders above ₹99").""",
    workflows={"grocery_quote": GROCERY_QUOTE_COMMON, "grocery_cart": GROCERY_CART_CHECK},
    popups=(
        PopupRule("Swiggy full-screen promo (e.g. credit card ad)", press=("cancel",), must_have_ids=("widget_image",)),
    ),
    hard_words=("apply now", "proceed"),
)

AMAZON_NOW = Connector(
    id="amazon_now",
    name="Amazon Now",
    category="grocery",
    packages=("in.amazon.mShop.android.shopping",),
    aliases=("amazon now", "amazon"),
    guide="""\
Amazon (Now = 10-minute delivery). Fastest entry: open_url("https://www.amazon.in/s?k=<query with + for spaces>").
Regular results show a "Delivery in 10 Mins" (amazon now) tile with "See All" - tap See All to enter Amazon Now.
Amazon Now pages are a WEB VIEW: the element list is empty, so read prices from the screenshot and use tap_point
(always pass the visible label). Cards show price, struck-through MRP, "% OFF", pack size; yellow "+" adds to the Now
cart (it turns into a "- 1 +" stepper). "Sponsored" and "Buy Again" tags may appear. The Now cart is the "Delivery from
Amazon Now" section of the bottom Cart tab (which also holds the user's other carts, e.g. eBooks/Pharmacy - never touch
those). If that section is absent, the Now cart is EMPTY: report it and go straight back to the search. With items the
section shows "Subtotal (n item)", "Add ₹X for ₹30 FREE delivery" (= ₹30 delivery below the threshold) and the items;
tapping an item opens the Now cart page with "- 1 +" steppers. Fastest path: search -> See All (Now) -> "+" on the best
match -> Cart tab -> read the Now section -> tap the item -> "-". Never proceed to checkout.""",
    workflows={"grocery_quote": GROCERY_QUOTE_COMMON + "- Amazon Now: prices are only in the screenshot; read them carefully.\n",
               "grocery_cart": GROCERY_CART_CHECK},
    hard_words=("proceed", "place your order"),
)

BLINKIT = Connector(
    id="blinkit",
    name="Blinkit",
    category="grocery",
    packages=("com.grofers.customerapp",),
    aliases=("blinkit", "grofers"),
    guide="Blinkit: guide not yet verified on device - explore carefully, prefer the search bar at the top.",
    workflows={"grocery_quote": GROCERY_QUOTE_COMMON, "grocery_cart": GROCERY_CART_CHECK},
    verified=False,
)

CONNECTORS = (ZEPTO, INSTAMART, AMAZON_NOW, BLINKIT)
