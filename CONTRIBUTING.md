# Contributing to 123Map

Thanks for helping. A few rules keep the project healthy.

## Ground rules

- **Clean-room.** Do not copy code or assets from closed-source apps, and do not reverse-engineer them. Format compatibility work must be based on public documentation or on code under a compatible licence.
- **License.** By contributing, you agree that your work is released under GPL-3.0-or-later.
- **No personal data.** Never commit real survey data, credentials, NTRIP passwords or signing keys. Test fixtures are synthetic and come from `scripts/make_*`.

## Workflow

1. Open an issue first for anything bigger than a small fix.
2. Branch from `main`, keep commits focused, and write messages in the imperative mood ("Add …", "Fix …").
3. Run `scripts\build.ps1 -Task "test lint assembleDebug"`. It must pass with 0 test failures and 0 lint errors.
4. Every user-visible string needs both an English (`values/`) and an Indonesian (`values-in/`) version. English is the default.
5. Open a pull request that explains what changed and how you tested it, on a device if possible.

## Style

- Use Kotlin with the official code style. UI is Jetpack Compose with the brand tokens from `core/designsystem`.
- Pure logic, such as geometry, parsing and formats, goes in testable functions with unit tests. UI gets Robolectric tests with test tags.
