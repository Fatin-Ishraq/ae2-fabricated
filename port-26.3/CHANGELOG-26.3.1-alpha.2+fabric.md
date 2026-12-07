# Applied Energistics 2: Fabricated 26.3.1-alpha.2+fabric

Unofficial Fabric port of Applied Energistics 2 for Minecraft 26.3. Please report bugs to the Fabricated issue tracker, not to the AE2 team.

## Fixes

- **Tech Reborn compatibility (#5):** the game no longer gets stuck on "Preparing world generation" (and dedicated servers no longer refuse to start) when Tech Reborn is installed. Tech Reborn's AE2 grinder recipes use the item tags `c:certus_quartz` and `c:ores/certus_quartz`, which AE2 Fabricated did not provide. On 26.3 a recipe that names a missing tag stops the whole datapack from loading. AE2 Fabricated now provides both tags. `c:certus_quartz` holds the certus quartz crystals. `c:ores/certus_quartz` is empty, because AE2 has no certus ore.
- **Pick block on cables (#1):** middle-clicking a cable, bus or other part in creative now gives you that cable or part (or facade), not the placeholder "AE2 Cable and/or Bus" item.

## Notes

- Built and tested with Fabric Loader 0.20.1 and Fabric API 0.166.2+26.3. Tested with Tech Reborn 6.2.2 and RebornCore 6.2.2.
- Storage cells and the ME Terminal: we couldn't reproduce items in storage cells (ME Drive or ME Chest) not showing in the ME Terminal. Cells added to a running drive, items inserted through the terminal or the ME Chest, items with enchantments, names or potion data, and dedicated servers all worked in testing. If this still happens to you, please open an issue with your mod list, your `latest.log` and the steps to reproduce it.
