# Dingus XP Shop

A server-side Fabric mod for Minecraft Java 26.3. Players spend experience points, trade directly and bid on other players’ items. They join with an unmodified client.

[Download the server JAR](https://github.com/chaiistasty/dingus-xp-shop/releases/latest) · [Player and admin guide](GUIDE.md) · [Example catalogue](examples/catalogue.json) · [Dingus SMP](https://chaiistasty.online/dingus)

### First run

1. Back up your world and player data. Try the mod on a disposable server first.
2. Use Java 25, Fabric Loader 0.19.5 and Fabric API 0.162.0+26.3. Put the shop JAR in the server's `mods/` folder.
3. Start the server. Edit the generated `config/dingus-xp-shop.json` and run `/shop reload` as an administrator.

| Command | What a player can do |
| --- | --- |
| `/trade <player>` | Offer items or XP. Changing either offer clears both confirmations. |
| `/shop search stone` | Check quantity and total XP before buying or selling. Unlock the shop once by reaching level 30. |
| `/auction sell 1000 30m 8` | Review a listing for eight held items with a starting bid of 1,000 XP. |
| `/auction claim` | Collect outbid refunds, proceeds and items, even after spending XP. |

The mod uses the sidebar slot. For restores, keep player data and the auction ledger together. Read the [storage notes](GUIDE.md#player-auction-bazaar) before moving worlds.

### Check a price without starting a server

```sh
python3 catalogue.py examples/catalogue.json --offer minecraft:stone --count 65
```

A bundle of 64 costs 312 points in this example. The 65-item quote is **317 to buy, 158 to sell**. Rounding happens once on the total. Run without `--offer` for counts by category. This offline check covers identifiers, quantities, prices and the enabled flag. The running server resolves item registries and enchantment rules.

### Build and verify

Python 3.10+ and JDK 25 are sufficient for arithmetic and catalogue tests.

```sh
python3 build.py test
python3 -m unittest -v
```

For the complete JAR, point the builder at an initialized Fabric 26.3 server with one Fabric API JAR in `mods/`. The builder reads its `libraries/`, `versions/` and nested Fabric API modules. It writes only under the checkout's `build/` directory.

```sh
python3 build.py check --server "/path/to/fabric-server"
```

`check` compiles production and integration test sources separately, packages only the mod, and runs XP arithmetic. For a custom classpath use `--classpath-file` with a single platform-separated list of JAR paths. The server-side fixtures under `tests/java` manipulate temporary players, storage and server state. They are excluded from the release. CI runs the standalone checks. A full in-game test requires an isolated server.

[Contributing](CONTRIBUTING.md) · [MIT](LICENSE) · Independent project. No affiliation with Mojang or Microsoft.
