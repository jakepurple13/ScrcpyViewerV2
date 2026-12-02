# Contributing to Scrcpy Vwr

Thanks for helping. This file covers how to report problems, set up a build, and send a change.

Everyone taking part follows the [Code of Conduct](CODE_OF_CONDUCT.md).

## Reporting bugs and asking for features

Open an [issue](https://github.com/jakepurple13/ScrcpyViewerV2/issues). For a bug, include:

- The app version (Settings › Help › About Scrcpy Vwr) and your OS.
- The phone model and Android version, if a device is involved.
- What you did, what you expected, and what happened.
- Logs or a screenshot if you have them.

Report security problems privately through a
[private advisory](https://github.com/jakepurple13/ScrcpyViewerV2/security/advisories/new), not in a public issue.

## Building

The requirements and commands are in [Building from source](README.md#building-from-source). In short:

```bash
./gradlew :composeApp:run       # run the app
./gradlew :composeApp:jvmTest   # run the unit tests
```

## Sending a change

1. For anything larger than a small fix, open an issue first so we can agree on the approach.
2. Branch from `main`. Name the branch by kind: `feat/…`, `fix/…`, `chore/…`, `docs/…`.
3. Write commit messages and the PR title as [Conventional Commits](https://www.conventionalcommits.org/), with a
   scope when one fits: `feat(bugreport): open one crash from Timeline`, `fix(network): …`.
4. Add or update tests for what you changed, and run `./gradlew :composeApp:jvmTest` before you push.
5. Open a pull request against `main`. Say what changed and why, and how you tested it. Add screenshots for UI
   changes. CI must pass on macOS, Windows and Linux before a merge.

## UI changes

Every screen, tab, sheet and dialog must work at every window size, from the window's minimum size to full screen.
The rules, the shared building blocks in `ui/common`, and the motion rules are in [CLAUDE.md](CLAUDE.md); read it
before building or changing UI. In short:

- Check the change at a 360 dp window, at 520, at 700, and at full size. Only narrow layouts may change.
- Add narrow scene tests at 360, 520, 700 and 1000 dp. Add a new screen to `ui/NarrowWidthsTest.kt`.
- Animate size and position changes with `layoutSpring()`, and respect reduce motion (`LocalReduceMotion`).
- In tests, pass `motion` or `LocalReduceMotion` explicitly: CI on macOS and Windows reports reduce motion on.

Screenshot tests run with `./gradlew :composeApp:jvmTest -Pscreenshots`. Wide renders should match before and after a
change.

## Releases

Maintainers release by following [Releasing](README.md#releasing). Contributors don't need to bump versions or tag.

## License

By contributing, you agree that your contributions are licensed under the [Apache License 2.0](LICENSE), the same
license as the project.
