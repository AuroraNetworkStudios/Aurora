---
order: 11
---

# Permissions

List of the permissions the plugin uses

| Permission | Description | Defaults to |
| --- | --- | --- |
| `aurora.core.admin` | Use every `/aurora` admin command and the stash admin commands. Includes every `aurora.core.admin.*` permission below. | OP |
| `aurora.core.admin.reload` | Use `/aurora reload` | OP |
| `aurora.core.admin.dispatch` | Use `/aurora dispatch` | OP |
| `aurora.core.admin.meta` | Use the `/aurora meta` commands | OP |
| `aurora.core.admin.dbmigrate` | Use `/aurora dbmigrate` | OP |
| `aurora.core.admin.gui` | Use `/aurora gui open` and `/aurora gui reload` | OP |
| `aurora.core.admin.registeritem` | Use `/aurora registeritem` | OP |
| `aurora.core.admin.unregisteritem` | Use `/aurora unregisteritem` | OP |
| `aurora.core.admin.giveitem` | Use `/aurora giveitem` | OP |
| `aurora.core.admin.stash` | Use `/stash add` and `/stash clear` | OP |
| `aurora.core.admin.stash.other` | Use `/stash view <player>` | OP |
| `aurora.core.admin.debug.itemid` | Use `/aurora debug itemid` | OP |
| `aurora.core.admin.debug.blockinfo` | Use `/aurora debug blockinfo` | OP |
| `aurora.core.admin.debug.blockremove` | Use `/aurora debug blockremove` | OP |
| `aurora.core.admin.debug.latency` | Use `/aurora debug latency` | OP |
| `aurora.core.admin.leaderboard.clear` | Use `/aurora leaderboard clear` | OP |
| `aurora.core.user` | Every user permission below. | Everyone |
| `aurora.core.user.stash.open` | Open the item stash with `/stash` | Everyone |
| `aurora.core.user.language` | Choose a language with `/language`. See [Per player localization](<Per player localization.md>). | Nobody |
| `aurora.leaderboard.prevent.<board>` | Players with this permission are not added to the given leaderboard, for example to hide staff. `aurora.leaderboard.prevent.*` covers every leaderboard. | Nobody |