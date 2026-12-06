# jcode

A lightweight VS Code–style IDE built with Java / Maven / Swing / FlatLaf / JGit.

Focus areas:

- Open a folder and edit code
- Find / replace (in file / workspace)
- Git (status / stage / unstage / commit / diff)

> EGit is an Eclipse plugin. This standalone app uses **JGit**, the same engine EGit is built on.

## Requirements

- JDK 21+
- Maven 3.9+

## Run

```bash
mvn -q compile exec:java
```

Start with a folder:

```bash
mvn -q compile exec:java -Dexec.args="C:/path/to/project"
```

Fat jar:

```bash
mvn -q package
java -jar target/jcode-0.1.0-SNAPSHOT.jar
```

On Windows you can also use `run.bat` (it packages with Maven first if the jar is missing).

## Workspace search (ripgrep)

If [ripgrep](https://github.com/BurntSushi/ripgrep) is available, workspace search runs it as an external process and streams results from JSON. **ripgrep is not bundled.** When it cannot be found, the app falls back to the Java implementation and appends `Java · no ripgrep` after the result counts.

Lookup order:

1. `rg.exe` (Windows) or `rg` (Linux / macOS) next to the jar (optional drop-in)
2. The working directory at launch (optional drop-in)
3. Menu **File → Configure ripgrep Path…**
4. `PATH`

### Install (recommended)

- Windows: get it from [ripgrep Releases](https://github.com/BurntSushi/ripgrep/releases) or a package manager, then put it on `PATH` or set the path from the menu.
- Linux / macOS: if the package’s `rg` is on `PATH`, it works as-is.

Match case, regex, whole word, and Include / Exclude behave as before. Regex is evaluated by ripgrep (Rust regex), not Java `Pattern`. Whole word uses ripgrep’s Unicode word boundaries. ASCII-only string searches run once; non-ASCII (e.g. Japanese) and regex searches run twice (UTF-8 and Windows-31J / Shift_JIS / MS932) and keep lines that decode cleanly. “Open Files Only” still uses the Java search path so unsaved buffers are included.

## Main shortcuts

| Action | Key |
|--------|-----|
| Open Folder | Ctrl+Shift+O |
| Open File | Ctrl+O |
| Save | Ctrl+S |
| Find | Ctrl+F |
| Replace | Ctrl+H |
| Search in Files | Ctrl+Shift+F |
| Source Control | Ctrl+Shift+G |
| Explorer | Ctrl+Shift+E |
| Zoom In | Ctrl+= / Ctrl+Scroll up |
| Zoom Out | Ctrl+- / Ctrl+Scroll down |
| Reset Zoom | Ctrl+0 |

## Layout

```
┌──────────┬─────────────────────────────┐
│ Explorer │  Editor tabs                │
│ Search   │  Find/Replace bar           │
│ Git      │  RSyntaxTextArea            │
├──────────┴─────────────────────────────┤
│ Status bar                             │
└────────────────────────────────────────┘
```

## Modules

| Package | Role |
|---------|------|
| `com.jcode.ui.editor` | Tabbed editor |
| `com.jcode.ui.search` | In-file and workspace search |
| `com.jcode.ui.git` | Source Control view |
| `com.jcode.service` | SearchService / GitService |

## Easy next additions

- Terminal (ProcessBuilder + JPanel)
- Multi-select stage / discard
- push / pull / fetch (auth UI)
- Settings UI (theme / font)
