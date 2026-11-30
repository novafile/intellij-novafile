# Changelog

## 0.2.1

- Named "NOVA: Notation for Objects, Values & Agents" to set it apart from other languages called Nova, with a full description and an icon
- Asks for an IDE restart after installation, because TextMate loads the NOVA grammars only at startup; before, files stayed unhighlighted until the next restart

## 0.2.0

- Syntax highlighting, bracket matching and comments for `.nova` documents, `.novs` schemas and `.nova-patch` patches, from the same TextMate grammars as the VS Code extension
- Diagnostics, schema validation, outline, hover, completion and formatting through the `nvf-lsp` language server, found on `PATH` or in `~/.cargo/bin`
