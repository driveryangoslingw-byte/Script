# Gambler Craft 1.0.0

A Minecraft Java Edition 1.20.1 Fabric mod by MusicUndFilm.

Craft a Lucky Dice with four gold nuggets surrounding a bone. Right-click to consume a die and roll for diamonds (5%), emeralds (15%), gold (20%), bread (20%), speed (20%), or slowness (20%). Creative mode does not consume dice. All rewards are resolved on the logical server. No network telemetry, external services, or real-money mechanics.

Requires Java 17, Fabric Loader 0.15.11 or newer, and Fabric API for 1.20.1. Install the built JAR and Fabric API in the mods directory on both client and dedicated server.

Build with Gradle 8.7: gradle build. The output is build/libs/gambler-craft-1.0.0.jar. GitHub Actions provides a downloadable artifact on the gambler-craft branch.

Test in game: /give @s gamblercraft:lucky_dice 16. Verify the recipe, consumption, cooldown, rewards and multiplayer behavior.
