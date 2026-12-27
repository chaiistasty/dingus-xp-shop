# Running a shop

## Players

- **Shop unlock:** reach level **30** once (1,395 XP from zero). The unlock costs no XP and stays unlocked after spending XP, death/respawn, reconnects, and server restarts. Below level30, `/shop`, search, quantity selection, and all buy/sell transfers are locked. The message tells players what they need.
- The unlock is saved in the world's normal player-data files using a server-only Fabric attachment. Keep player-data files when moving the world; there is no extra unlock config or client download. Already-online/newly-joining players at level30 or above qualify; there is no historical peak-level record for players who dropped below30 before installing this feature.
- `/shop` — Buy Items, Sell Items, and Help.
- `/shop search <name>` — search the catalogue, e.g. `/shop search mending`.
- Buy: choose a category and product, adjust individual item counts, or click **Set quantity** and type an exact count. Apply returns to the confirmation menu; it does not buy anything. Counts can span multiple stacks (up to 2,304 items), subject to inventory capacity and XP.
- Sell: choose an owned item, adjust the number of items, or use **Set quantity**, then confirm. “All matching items” includes matching stacks in your main inventory and hotbar. Items stay owned until confirmation.
- `/trade` remains available before the shop unlock — player list; incoming requests appear as emerald icons. Left click an incoming request to accept; right click to decline.
- `/trade <player>` — send a request, valid for 60 seconds.
- `/trade accept <player>` or `/trade decline <player>` — respond directly.
- `/trade xp <points>` — set the exact whole-point XP offer during a trade.
- `/trade cancel` — cancel your active trade or pending requests.

In a trade, your offer appears on the left and the other player’s on the right. Click your inventory: left offers the whole stack, right adds one item to the offer. Click an item in your own offer: left removes it, right reduces its quantity by one. XP controls add/subtract 100 or 550 points; use `/trade xp` for precise amounts.

Both players confirm. Every change to an offer clears both confirmations. A player’s inventory or XP changing after confirmation also invalidates consent. Closing either menu, disconnecting, death, or a five-minute trade timeout cancels the exchange. Make room before confirming; exchanges never deliver items by dropping them on the ground. Your original items stay in your own inventory until a successful exchange.

## Season 1 economy

Prices are fixed raw XP points; the menu also shows their equivalent levels starting from zero. NPC resale is 50%, rounded down. Totems cost at least 10,670 XP (level65), Mending 12,895 XP (level70), and FortuneIII 20,920 XP (level85). Gear, food, rockets, pearls and combat supplies have higher prices. Use the current server catalogue for final bundle prices.

Curse books and non-allowlisted enchantments cannot be bought or sold to NPCs. This excludes future XP-boost enchantments, including enchanted gear containing them. End-only supplies, Eyes of Ender, mace, heavy core, all smithing templates, and selected rare exploration rewards remain disabled in the editable catalogue. Pearls and ender chests remain available. Disabled entries retain their IDs and reasons so the owner can restore End stock later.

Purchases cost `ceil(buyXp × itemCount / quantity)`; sales pay `floor(buyXp × itemCount / (quantity × 2))`. Preview and confirmation show the quantity, fixed points, levels from zero and remaining balance. Typed quantities and secure `/trade` exchanges continue to work.

## Player auction bazaar

- `/auction` or `/ah` opens the vanilla auction menu; also available from `/shop`.
- `/auction mine` shows your listings; `/auction search <name>` filters listed items.
- Select Create auction, choose your item, then type its quantity, starting XP bid and duration. Review and confirm to list.
- `/auction sell <starting-XP> <duration> [count]` reviews the item in your selected hotbar slot. Examples: `/auction sell 1000 30m 8`, `/auction sell 5000 1d`.
- Select a listing to type a bid and review your remaining XP before confirming.
- `/auction claim` opens claims for refunds, winning items, unsold returns and sale proceeds. Click Claim available to collect what fits; remaining assets stay stored.

Durations range from 1 second to 24 hours; suffixes are `s`, `m`, `h`, `d`. There are no listing fees or auction taxes; the seller receives the full winning bid. Five active listings per seller and 1,000 server-wide. Each listing holds one owned stack, including its real custom components. Items are held after listing confirmation; bids are held after bid confirmation. Outbid XP becomes a claim. Raising your own highest bid debits only the difference. Auctions with bids cannot be cancelled. Expired auctions settle while players are offline and after restart.

The permanent level 30 shop unlock also gates browsing, posting and bidding. Claiming remains available after spending XP and does not require an unlock. Finish an active trade before an auction transfer.

Auctions use `world/data/dingus-auctions.json`, its recovery backup, and persistent player transaction markers. Keep world player data and auction ledger together when backing up or restoring. A storage failure pauses transfers until restart/recovery. Never delete auction files to clear a storage error.

## XP sidebar

Each player receives a private vanilla scoreboard sidebar with actual XP points and their current level. Changes made by this mod update immediately; outside XP changes are checked once a second. No client mod is required. The sidebar occupies Minecraft’s standard sidebar slot while connected.

## Owner settings

Edit `config/dingus-xp-shop.json`, then use administrator-only `/shop reload`. Each entry includes an ID, item, category, bundle quantity, fixed `buyXp` and `enabled`. Enchanted variants include `enchants`; potions include `potion`. Enable specific disabled End entries when ready, keeping `economyVersion:2` and `resalePercent:50`.

Existing version 1 catalogues migrate once with an exact `.economy-v1.bak` backup. Malformed configs retain the last valid catalogue on reload and fail clearly at initial startup. The migration raises prices and disables stock in place; repeating reload does not multiply prices again. Fresh servers receive the same season catalogue when the mod first loads. Owner-edited prices and new recipe mods require renewed balance review.

Sellable items must match an enabled NPC product’s components exactly and be undamaged. Player trading/auctions preserve custom components and are separate from NPC stock restrictions. The dragon egg and administrative items are excluded from NPC stock. This mod does not enforce the End lock or farm-building rules itself.
