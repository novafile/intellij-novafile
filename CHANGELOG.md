# Changelog

## Unreleased

- Sealing commands under Tools → NOVA Secrets and in the editor's context menu: Seal Secrets, Set Secret… (typed into a password field and sealed straight into the file) and Reveal Sealed Value (at the caret, once). The plugin passes your age identity from `NOVA_IDENTITY` or `~/.config/nova/identities` to the language server, and asks before sealing under a data key other than the one you last used

## 0.3.2

- Sealed values (NOVA proposal 0012) and `@file`/`@env` references (proposal 0013): `@sealed("…")`, `@file("…")` and `@env("…")` values and `@seal` header lines are highlighted, from the updated TextMate grammars of the VS Code extension
- The bundled `nvf-lsp` is updated from 0.2.0 to 0.8.4, which validates sealed documents and references, and brings schema catalogs and imports, the standard library, classified values, record rules and template language 0.2. See the nova release notes for 0.3.0 to 0.8.4

## 0.3.1

- Livelier schema colours: field names, the optional-field `?`, attributes such as `@id(…)` and `@range(…)`, and types (`Robot`, `string`, `u8`, …) now have their own colours, adjustable under Settings → Editor → Color Scheme → NOVA
- The leading `#` of comments now has the comment colour, in every NOVA file
- Settings → Languages & Frameworks → NOVA chooses the language server: automatic (native when found, else bundled), always bundled, or a native `nvf-lsp` at a path you pick. Applying restarts running servers; problems link to the page
- The plugin page links to <https://novafile.dev/> as its homepage and to the novafile organisation on GitHub as its vendor

## 0.3.0

- No separate install needed: the plugin bundles the WebAssembly (WASI) build of `nvf-lsp` 0.2.0 and runs it inside the IDE on [Chicory](https://chicory.dev/) when no native `nvf-lsp` is on `PATH` or in `~/.cargo/bin`. A native server is still preferred, because it is faster on large files
- Declares `.nova`, `.novs`, `.nova-patch` and `.novapatch` statically, so once the plugin is on the JetBrains Marketplace, IDEs can suggest it when such a file is opened

## 0.2.1

- Named "NOVA: Notation for Objects, Values & Agents" to set it apart from other languages called Nova, with a full description and an icon
- Asks for an IDE restart after installation, because TextMate loads the NOVA grammars only at startup; before, files stayed unhighlighted until the next restart

## 0.2.0

- Syntax highlighting, bracket matching and comments for `.nova` documents, `.novs` schemas and `.nova-patch` patches, from the same TextMate grammars as the VS Code extension
- Diagnostics, schema validation, outline, hover, completion and formatting through the `nvf-lsp` language server, found on `PATH` or in `~/.cargo/bin`
