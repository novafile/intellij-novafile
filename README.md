# NOVA: Notation for Objects, Values & Agents — for JetBrains IDEs

Language support for [NOVA](https://novafile.dev/), the *Notation for Objects, Values & Agents*: a typed,
indentation-exact serialization format with schemas, conditional patches and total templates. Not to be
confused with other languages called Nova.

The plugin works in IntelliJ IDEA, RustRover and the other IntelliJ-based IDEs from 2026.2 on. It highlights
every kind of NOVA file and connects the IDE to the `nvf-lsp` language server from the
[reference implementation](https://github.com/novafile/nova).

## Features

| | `.nova` documents and templates | `.novs` schemas | patches |
| --- | --- | --- | --- |
| Syntax highlighting | ✓ | ✓ | ✓ |
| Comment toggling, bracket matching | ✓ | ✓ | ✓ |
| Diagnostics (syntax, schema validation) | ✓ | ✓ | ✓ |
| Hover | ✓ | ✓ | ✓ |
| Structure / document symbols | ✓ | ✓ | ✓ |
| Completion | ✓ | ✓ | ✓ |
| Formatting | ✓ | ✓ | ✓ |

Highlighting, comment toggling and bracket matching work without the language server. Diagnostics, hover,
structure, completion and formatting come from `nvf-lsp`.

Highlighting uses the TextMate grammars of [vscode-novafile](https://github.com/novafile/vscode-novafile), so
both editors color NOVA the same way. They cover the whole text syntax
([spec §4](https://github.com/novafile/spec/blob/main/SPEC.md)): directives, block records and lists, tables,
plain scalars classified exactly like the parser, strings and block strings, flow values, typed literals and
variants, templates (§9), patches (§7.4) and schemas (§6.1).

### Files

| Kind | Files |
| --- | --- |
| Documents and templates | `*.nova` |
| Schemas | `*.novs` |
| Patches | `*.nova-patch`, `*.novapatch` |

`*.patch` files are not claimed, because the IDE's diff support owns that extension; name NOVA patches
`*.nova-patch` to get highlighting.

## Installing

Add `https://novafile.github.io/intellij-novafile/updatePlugins.xml` under Settings → Plugins → ⚙ →
Manage Plugin Repositories, then search the Marketplace tab for **NOVA: Notation for Objects, Values &
Agents** and install it. New releases show up as plugin updates.

Or download the zip from [Releases](https://github.com/novafile/intellij-novafile/releases) and use
Settings → Plugins → ⚙ → Install Plugin from Disk.

## Language server

Install `nvf-lsp` with Cargo:

```sh
cargo install novafile-lsp                  # from crates.io
# or, from a checkout of https://github.com/novafile/nova
cargo install --path crates/novafile-lsp
```

The plugin looks for `nvf-lsp` on `PATH`, then in `~/.cargo/bin`, because IDEs started from a desktop
launcher often do not see the shell's `PATH`. Without it, highlighting keeps working and a notification
explains how to install the server; reopen a NOVA file after installing it. The language server widget in
the status bar shows whether the server runs and lets you restart it.

The server reads every `.novs` file in the project, so a document's `@schema infrastructure@1.0.0` line is
validated against the matching schema automatically. Saved schema edits are picked up right away.

## Development

With [Task](https://taskfile.dev) (`task` lists everything):

```sh
task build          # build/distributions/intellij-novafile-*.zip
task test           # headless IntelliJ IDEA tests
task verify         # Plugin Verifier against IntelliJ IDEA and RustRover
task run            # sandbox IDE with the plugin
task sync           # refresh bundle/ from ../vscode-novafile
task ci             # what CI runs
```

Builds download IntelliJ IDEA `platformVersion` (see `gradle.properties`). To use an installed IDE instead,
pass `-PlocalIde=/path/to/ide` or set `localIde` in `~/.gradle/gradle.properties`.

The grammars in `bundle/syntaxes` are generated in vscode-novafile; edit them there and run `task sync`.
TextMate loads bundles from a directory, so `bundle/` ships as loose files next to the plugin jar.

**Local plugin repository:** `task publish:local` writes the zip and an `updatePlugins.xml` to
`~/.local/share/intellij-novafile/plugin-repo`. Add
`file:///home/<you>/.local/share/intellij-novafile/plugin-repo/updatePlugins.xml` once under Settings →
Plugins → ⚙ → Manage Plugin Repositories; each local build then shows up as an update.

**Release:** add a `## <version>` section to `CHANGELOG.md` (it becomes the change notes) and push a tag
`v<version>`. The release workflow creates a GitHub Release with the zip and points the plugin repository on
GitHub Pages to it; it also signs and publishes to the JetBrains Marketplace once the repository secrets
`CERTIFICATE_CHAIN`, `PRIVATE_KEY`, `PRIVATE_KEY_PASSWORD` and `PUBLISH_TOKEN` are set.

## Links

- Website: <https://novafile.dev/>
- Specification: <https://github.com/novafile/spec> ([SPEC.md](https://github.com/novafile/spec/blob/main/SPEC.md))
- Reference implementation, CLI `nvf` and language server `nvf-lsp`: <https://github.com/novafile/nova>
- VS Code extension: <https://github.com/novafile/vscode-novafile>
- Issues: <https://github.com/novafile/intellij-novafile/issues>

## License

The plugin code is licensed under either the [EUPL-1.2](LICENSE-EUPL) or the [MPL-2.0](LICENSE-MPL), at your
option. The grammar definitions in `bundle/syntaxes` are part of the format definition and licensed under
[Apache-2.0](LICENSE-APACHE), like the [specification](https://github.com/novafile/spec). The NOVA name and
the star logo (`pluginIcon*.svg`) are not licensed; all rights reserved. See [LICENSE](LICENSE).
