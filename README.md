# Arcana Table (Project Chimera)

The Android app **Arcana Table** as it's built today: the [Arcana Table](https://github.com/AARMOU/arcana_table) interface running on the open-source [Forge](https://github.com/Card-Forge/forge) rules engine. Test Commander and 60-card decks against AI offline, or with friends over Wi-Fi and online.

**[Get it on Google Play](https://play.google.com/store/apps/details?id=com.arcanatable)** · [Project page](https://aarmou.github.io/arcana_table/) · [Changelog](CHANGELOG.md) · [Source for each build](https://github.com/AARMOU/arcana-chimera/releases)

The app is in active beta. Some cards and prompts may not work as expected.

## How it's built

- `scripts/` stages the Arcana interface and a pinned Forge commit, then applies this project's changes to both.
- `arcana-overlay/` holds the app code that exists only here, and `forge-host/` connects the app to Forge.
- The **Arcana + Forge APK build** workflow makes the test APK, the unsigned Play bundle and the matching source release.
- **[docs/TESTING.md](docs/TESTING.md)** lists every test, how to run it, and the rules for changes. Start there if you're working on this code.
- [docs/PLAY_STORE_RELEASE.md](docs/PLAY_STORE_RELEASE.md) covers releasing.

Pinned Forge commit: `d5ae75d13e3d9611fbb1400476b5732e0b16f349` (Forge master after 2.0.16, December 19, 2026).

## License

GPL-3.0. See [LICENSE](LICENSE), [the scope and third-party notices](LICENSE_SCOPE.md) and [source distribution](docs/GPLV3_RELEASE_READINESS.md). Do not commit Wizards artwork, copied card databases or unreviewed third-party code.

Unofficial fan project, not affiliated with or endorsed by Wizards of the Coast.

## Project history

This began in November 2026 as an experiment comparing Forge with the Argentum engine. Its original plan and results are in [docs/EVALUATION.md](docs/EVALUATION.md), [docs/DECISIONS.md](docs/DECISIONS.md) and [docs/FRANKENARCANA.md](docs/FRANKENARCANA.md), and the first README is in this file's git history.
