---
order: 9
---

# Economy providers

List of supported economy plugins.

These plugins can be used in money rewards and in money related places in all Aurora plugins. Use the name in the left column whenever you need to reference a provider (for example `economy={CoinsEngine}` or `default-economy-provider`). Names are case sensitive.

| Provider name | Notes |
| --- | --- |
| `Vault` | Any economy plugin that hooks into Vault. |
| `Essentials` | Only if the Essentials economy is enabled. |
| `CMI` | Only if the CMI economy is enabled. Not loaded when the Essentials economy is available. |
| `EliteMobs` |  |
| `EcoBits` | Supports multiple currencies. The default currency is the first one defined in EcoBits. |
| `PlayerPoints` |  |
| `CoinsEngine` | Supports multiple currencies. The default currency is `coins`. |
| `ExcellentEconomy` | Experimental. Supports multiple currencies. The default currency is `coins`. |
| `RoyaleEconomy` |  |
| `RoyaleEconomyBank` | Same as above, but will target the players bank. |

# Default provider

Actions and requirements that don't name a provider use the default one. With `default-economy-provider: "auto-detect"` in the [Main config](<Main config.md>), Aurora picks one in this order: Essentials or CMI, then Vault, then the first one found from EliteMobs, EcoBits, PlayerPoints, ExcellentEconomy, CoinsEngine and RoyaleEconomy. You can force a specific one by setting its name instead. The chosen provider is logged to the console on startup.

# Currencies

Providers that support multiple currencies accept a currency ID, for example:

```
[give-money] 100 economy={CoinsEngine} currency={gems}
```

See [Command dispatcher](<Command dispatcher.md>) and [Custom menus requirements](<Custom menus requirements.md>) for the exact syntax.