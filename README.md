# NOVA for IntelliJ

Language support for NOVA (Notation for Objects, Values & Agents) in IntelliJ-based IDEs (2026.2+):
`.nova` documents, `.novs` schemas and `.nova-patch` patches.

- **Highlighting, brackets, comments**: the TextMate grammars from
  [vscode-novafile](https://github.com/novafile/vscode-novafile), vendored in `bundle/`.
- **Diagnostics, hover, completion, formatting, …**: the `nvf-lsp` language server via the
  IntelliJ LSP API. Install it with `cargo install novafile-lsp`; the plugin looks for it on
  `PATH`, then in `~/.cargo/bin`.

## Install

Add `https://novafile.github.io/intellij-novafile/updatePlugins.xml` under Settings → Plugins → ⚙ →
Manage Plugin Repositories, then install **NOVA** from the Marketplace tab; new releases show up as
updates. Or download the zip from [Releases](https://github.com/novafile/intellij-novafile/releases)
and use Install Plugin from Disk.

## Build

With [Task](https://taskfile.dev) (`task` lists everything):

```sh
task build          # build/distributions/intellij-novafile-*.zip
task test           # headless IntelliJ IDEA tests
task verify         # Plugin Verifier against IntelliJ IDEA and RustRover
task run            # sandbox IDE with the plugin
task sync           # refresh bundle/ from ../vscode-novafile
task ci             # what CI runs
```

Builds download IntelliJ IDEA `platformVersion` (see `gradle.properties`). To use an installed
IDE instead, pass `-PlocalIde=/path/to/ide` or set `localIde` in `~/.gradle/gradle.properties`.

**Local plugin repository:** `task publish:local` writes the zip and an `updatePlugins.xml` to
`~/.local/share/intellij-novafile/plugin-repo`. Add
`file:///home/<you>/.local/share/intellij-novafile/plugin-repo/updatePlugins.xml` once under
Settings → Plugins → ⚙ → Manage Plugin Repositories; each local build then shows up as an update.

**Release:** add a `## <version>` section to `CHANGELOG.md` (it becomes the change notes) and push a
tag `v<version>`. The release workflow creates a GitHub Release with the zip and points the plugin
repository on GitHub Pages to it; it also signs and publishes to the Marketplace once the repository
secrets `CERTIFICATE_CHAIN`, `PRIVATE_KEY`, `PRIVATE_KEY_PASSWORD` and `PUBLISH_TOKEN` are set.
Pre-release versions like `0.3.0-beta.1` go to the Marketplace `beta` channel; the tag filter only
matches `vX.Y.Z`, so push those with `./gradlew publishPlugin -PpluginVersion=…` by hand.

## License

Plugin code: EUPL-1.2 or MPL-2.0. Grammars in `bundle/syntaxes`: Apache-2.0. See `LICENSE`.
