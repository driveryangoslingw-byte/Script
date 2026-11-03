# Map AH Seller — Fabric 1.21.1

**Latest: 1.2.0** — slower inventory clicks and a longer adjustable cooldown.

- Places exactly one empty map (`minecraft:map`) in hotbar slot 9; refuses to sell stacks.
- Inventory clicks spaced by at least 1.5 seconds.
- Waits 2 seconds after selecting the map before `/ah sell 34k`.
- Waits for a valid confirmation menu, then checks the green button.
- Waits for the map to disappear and the menu to close before next sale.
- **10-second** default cooldown after each verified sale. Choose 6, 10 or 15 seconds in the in-game O menu while stopped.
- Start: F8; Stop: F9; Menu: O.
- Stops instead of retrying if server does not respond as expected.

[**Download compiled mod JAR from the latest GitHub Actions build**](../../actions/workflows/build-map-ah-seller.yml)

Sources: [MapAHSeller_1.2.0_source.tar.xz](MapAHSeller_1.2.0_source.tar.xz).

Requires Minecraft Java 1.21.1, Fabric Loader and Fabric API. Not tested on your particular server; start with one map.
