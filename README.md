# jcode

A lightweight VS Code–style IDE built with Java / Maven / Swing / FlatLaf / JGit.

> EGit is an Eclipse plugin. This standalone app uses **JGit**, the same engine EGit is built on.

## Features

| Area | What you get |
|------|----------------|
| **Editor** | Open a folder, browse the tree, Quick Open (`Ctrl+P`), tabbed editing with syntax highlighting (RSyntaxTextArea), save / save all, dark/light theme |
| **Find / Replace** | In-file find (`Ctrl+F`) and replace (`Ctrl+H`); workspace search (`Ctrl+Shift+F`) with match case, regex, whole word, include/exclude; ripgrep when available |
| **Git** | Source Control view (`Ctrl+Shift+G`): status, stage / unstage, commit, diff (JGit) |
| **Jakarta EE call chain** | Right-side **JakartaEE** panel: trace **XHTML → Bean → Service → DAO → Table**, filter by layer, jump to source |
| **Extras** | Java outline, file history, recent folders/files, zoom, open in external editor |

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

## Usage

### Basics

1. Open a folder (**File → Open Folder…** / `Ctrl+Shift+O`)
2. Open a file from the Explorer or Quick Open (`Ctrl+P`)
3. Edit and save (`Ctrl+S`); use Find (`Ctrl+F` / `Ctrl+Shift+F`) and Git (`Ctrl+Shift+G`) as needed

### Jakarta EE call tracing

Use the right-side **JakartaEE** tab to show the call chain for the active file:

```text
XHTML → Bean → Service → DAO → Table
```

1. Open a file to analyze (`.xhtml` / `*Bean` / `*Service` / `*Dao`·`*Mapper` / MyBatis XML, etc.)
2. Click **Analyze** (scans the project, builds the graph, and shows rows related to the open file)
3. Select a row in any layer table to filter upstream/downstream relative to the anchor layer
4. **Clear filter** removes the selection filter and restores the post-analyze list
5. Double-click (or activate) a row to jump to the matching source location

Table columns:

| Layer | Columns |
|-------|---------|
| XHTML | File / Action / Button |
| Bean | Class / Method |
| Service | Class / Method |
| DAO | Class / Method / SQL |
| Table | Table / CRUD |

A ★ on a layer title marks the **anchor** (the layer of the file that was open when you analyzed).

Filter direction:

- Select a layer **deeper** than the anchor → keep only downstream (callees)
- Select a layer **shallower** than the anchor → keep only upstream (callers)
- Select the **anchor** layer → filter both directions

### Custom layer suffixes

Override class-name suffixes used for layer detection. Priority is **project &gt; user home &gt; defaults**:

| Scope | Path |
|-------|------|
| Project | `<project-root>/.jcode/jakartaee.properties` |
| User (all projects) | `~/.jcode/jakartaee.properties` |

```properties
bean.suffixes=Bean,Action,ActionBase
service.suffixes=Service
serviceImpl.suffixes=ServiceImpl
dao.suffixes=Mapper,Dao,DAO
```

- Comma-separated; matched with `String.endsWith` (case-sensitive)
- Omit a key → fall through to the next lower layer (user, then defaults)
- Empty value → clears that layer’s suffix list (even if a lower layer set it)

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

## Jakarta EE call graph (reference)

| Item | Detail |
|------|--------|
| Scope | Project `.xhtml` / `.java` / MyBatis-related `.xml` |
| Edges | XHTML→Bean, Bean→Service/DAO, Service→DAO, DAO→Table, plus same-class method calls inside Bean/Service |
| Index | Per project root; text cache keyed by file mtime |
| Starting view | Nodes tied to the open file and their related callers / callees |

### Layer detection

- Layers are decided from the **simple class-name suffix only** (`@Named` / `@Mapper` etc. are not used for layering)
- `@Named` / `@ManagedBean` names are used as EL aliases (display / linking)
- Priority: **DAO → ServiceImpl → Service → Bean**

Default suffixes:

| Layer | Suffixes |
|-------|----------|
| Bean | `Bean` |
| Service | `Service` |
| Service impl | `ServiceImpl` |
| DAO | `Mapper`, `Dao`, `DAO`, `DaoImpl`, `Repository`, `Client` |

### Call detection

- Via injected fields: `@Inject` / `@EJB` / `@ManagedProperty`, and `@Inject` constructor parameters
- Same class: `method()` / `this.method()` (non-accessor methods that exist on the same type; superclass methods and `get`/`set`/`is` are excluded)
- Pseudo-calls inside comments and string literals are ignored
- MyBatis: annotation SQL (`@Select`, etc.), mapper XML (`*Mapper.xml`, `*Dao.xml`, `*SqlClient.xml`, `*Client.xml`), `sqlSession.*(namespace.id)`, and `sqlSession.getMapper(XxxClient.class).method(...)` link DAO / Table
- Dao + Client pattern: `*Dao` / `*DaoImpl` (+ injected `SqlSession`) / `*Client` / `*SqlClient.xml`
- Table CRUD is inferred from SQL (C/R/U/D)

### Config keys

| Key | Meaning | Default |
|-----|---------|---------|
| `bean.suffixes` | Treated as Bean | `Bean` |
| `service.suffixes` | Treated as Service | `Service` |
| `serviceImpl.suffixes` | Treated as Service impl | `ServiceImpl` |
| `dao.suffixes` | Treated as DAO | `Mapper,Dao,DAO,DaoImpl,Repository,Client` |

Paths (UTF-8): project `.jcode/jakartaee.properties`, then user `~/.jcode/jakartaee.properties`, then the defaults above. Project keys override user keys; omitted keys fall through.

## Main shortcuts

| Action | Key |
|--------|-----|
| Open Folder | Ctrl+Shift+O |
| Open File | Ctrl+O |
| Go to File | Ctrl+P |
| Save | Ctrl+S |
| Save All | Ctrl+Shift+S |
| Close Editor | Ctrl+W |
| Find | Ctrl+F |
| Replace | Ctrl+H |
| Search in Files | Ctrl+Shift+F |
| Source Control | Ctrl+Shift+G |
| Explorer | Ctrl+Shift+E |
| Refresh Explorer | Ctrl+Shift+R |
| Open in External Editor | Alt+Enter |
| Toggle Dark / Light | F10 |
| Zoom In | Ctrl+= / Ctrl+Scroll up |
| Zoom Out | Ctrl+- / Ctrl+Scroll down |
| Reset Zoom | Ctrl+0 |
| Exit | Ctrl+Q |

## Layout

```
┌──────────┬─────────────────────────────┬────────────┐
│ Project  │  Editor tabs                │ JakartaEE  │
│ Explorer │  Find/Replace bar           │ (analyze)  │
│ Search   │  RSyntaxTextArea            │            │
│ Git      │                             │            │
├──────────┴─────────────────────────────┴────────────┤
│ Status bar                                          │
└─────────────────────────────────────────────────────┘
```

## Modules

| Package | Role |
|---------|------|
| `com.jcode.ui.editor` | Tabbed editor / JakartaEE panel |
| `com.jcode.ui.search` | In-file and workspace search |
| `com.jcode.ui.git` | Source Control view |
| `com.jcode.service` | SearchService / GitService |
| `com.jcode.service.jakartaee` | Call-graph index / trace / layer config |

## Easy next additions

- Terminal (ProcessBuilder + JPanel)
- Multi-select stage / discard
- push / pull / fetch (auth UI)
- Settings UI (theme / font / JakartaEE suffixes)
