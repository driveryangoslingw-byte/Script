# Map AH Seller — Fabric 1.21.1

Minecraft Java client mod. Automates selling one normal empty map (`minecraft:map`) at a time with `/ah sell 34k`, checks confirmation menu, and stops on unexpected states.

**O:** control panel, **F8:** start, **F9:** stop.

All source files are inside [MapAHSeller_source.tar.xz](MapAHSeller_source.tar.xz). The GitHub Actions workflow extracts them, builds the mod, and uploads the playable JAR as an artifact.

Workflow: [Build Map AH Seller](../../actions/workflows/build-map-ah-seller.yml).

Installation: Fabric Loader + Fabric API for Minecraft 1.21.1. Test with one map; not validated on this server. The auction confirmation must use a three-row GUI with confirmation at slot 15 (zero-based).
