# jcrawler — Claude skill pack

Source for a Claude Code plugin/skill (and a Claude Desktop MCP server) that lets Claude crawl websites with
jcrawler and write jcrawler-based Java crawlers. The scripts are JBang programs that resolve the published jcrawler
jars, so the pack needs only JBang and a JDK 21.

## Layout

```
skill-pack/
├── .claude-plugin/marketplace.json           ← local marketplace manifest
├── plugins/jcrawler/
│   ├── .claude-plugin/plugin.json
│   └── skills/jcrawler/
│       ├── SKILL.md                          ← Claude's instructions (CLI, MCP tools, library rules)
│       ├── scripts/Jcrawler.java             ← JBang launcher for the CLI
│       ├── scripts/JcrawlerMcpServer.java    ← JBang MCP stdio server (4 tools)
│       ├── scripts/logback.xml               ← keeps crawler logs on stderr for the MCP transport
│       └── examples/{crawl-request.json, routes-snippet.md}
├── install-skill.sh                          ← symlink into ~/.claude/skills, warm caches, print Desktop config
├── build-skill-zip.sh                        ← self-contained zip into dist/
├── VERSION
└── README.md
```

## Install into Claude Code

**Personal skill (recommended for this machine):**

```bash
skill-pack/install-skill.sh          # creates ~/.claude/skills/jcrawler -> plugins/jcrawler/skills/jcrawler
```

**Or as a plugin:** `/plugin marketplace add /path/to/jcrawler/skill-pack` then `/plugin install jcrawler@jcrawler`.

**Anywhere else:** `./build-skill-zip.sh`, then unzip `dist/jcrawler-<version>.zip` into that project's
`.claude/skills/`, or upload the zip through the claude.ai / Claude Desktop "Install Skill" flow.

## MCP server (Claude Desktop and Claude Code)

`scripts/JcrawlerMcpServer.java` speaks JSON-RPC 2.0 over stdin/stdout and exposes:

| Tool | Purpose |
|---|---|
| `jcrawler_crawl` | crawl from start URLs (strategy, globs, maxRequests ≤ 200, fields, http/browser/adaptive, engine) and return the items |
| `jcrawler_storage_list` | list datasets, key-value stores and request queues of a storage directory |
| `jcrawler_storage_export` | export a dataset as JSON or CSV text |
| `jcrawler_version` | report the jcrawler version |

Results persist under `~/.jcrawler/mcp-storage` (or the `storageDir` argument), purged on each crawl.

Claude Desktop: `install-skill.sh` prints the entry for `claude_desktop_config.json`:

| OS | Config file |
|---|---|
| macOS | `~/Library/Application Support/Claude/claude_desktop_config.json` |
| Linux | `~/.config/Claude/claude_desktop_config.json` |
| Windows | `%APPDATA%\Claude\claude_desktop_config.json` |

```json
{ "mcpServers": { "jcrawler": { "command": "/opt/homebrew/bin/jbang",
    "args": ["/ABS/PATH/jcrawler/skill-pack/plugins/jcrawler/skills/jcrawler/scripts/JcrawlerMcpServer.java"] } } }
```

Use the absolute `jbang` path (`which jbang`); Desktop does not inherit the shell PATH. Restart Desktop afterwards.
Stderr logs land in `~/Library/Logs/Claude/mcp-server-jcrawler.log`; the first line is `[jcrawler-mcp] ready`.

Claude Code: `claude mcp add jcrawler -- $(which jbang) /ABS/PATH/.../scripts/JcrawlerMcpServer.java`.

## Smoke test

```bash
cd plugins/jcrawler/skills/jcrawler
jbang scripts/Jcrawler.java version
printf '%s\n%s\n' '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' '{"jsonrpc":"2.0","id":2,"method":"tools/list"}' \
  | jbang scripts/JcrawlerMcpServer.java 2>/dev/null
```

## Versioning

`VERSION` is the pack version; the scripts pin `net.taptech.jcrawler:*:0.1.0-SNAPSHOT`. A SNAPSHOT resolves from
`~/.m2` (`mavenLocal`) after `./mvnw -o -q install -DskipTests` in the repo, or from the TapTech Nexus; bump the
`//DEPS` lines to a release version when jcrawler is released and bump `VERSION` before cutting a new zip.
