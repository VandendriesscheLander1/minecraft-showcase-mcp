# minecraft-showcase-mcp

An [MCP](https://modelcontextprotocol.io) server that lets AI agents test Minecraft: Java Edition mods in the real game.

Its main tool, `showcase`, places blocks on a stage in a test world, points the camera at them, and returns one cropped
screenshot plus a text report of every block that failed to place, changed, or has no model. This is one call:

![32 states of a modded block in one screenshot](docs/showcase.png)

It is based on [headlesshq/headlessmc-mcp](https://github.com/headlesshq/headlessmc-mcp), which provides everything
around it: launching clients and servers, reading logs, and controlling the game. See [Credits](#credits).

## Setup

Requires JDK 25.

```sh
git clone --recurse-submodules https://github.com/VandendriesscheLander1/minecraft-showcase-mcp.git
cd minecraft-showcase-mcp
./gradlew build
```

This creates `build/minecraft-showcase-mcp-0.1.0-runner.jar`. Add it to your MCP client, for example in `.mcp.json` for Claude Code:

```json
{
  "mcpServers": {
    "minecraft-showcase": {
      "command": "java",
      "args": ["-jar", "/path/to/minecraft-showcase-mcp-0.1.0-runner.jar"]
    }
  }
}
```

On Windows a running server locks its jar, so disconnect it before you rebuild.

### Connecting to your game

Clients started with `launch_client` and a modloader work right away. To use a game you start yourself, such as `runClient`
of your mod, put two mods into its mods folder (`run/mods`):

- [HMC-Specifics](https://github.com/headlesshq/hmc-specifics/releases) for your Minecraft version and modloader
- `hmc-mcp-bridge/build/libs/hmc-mcp-bridge-0.1.0.jar` from the build above, one jar for every version and modloader

The game then shows up in `list_instances`.

## Using `showcase`

It needs a client with a window (not headless) in a singleplayer world with cheats. It overwrites blocks around y 200 and changes
the game mode, time and weather, so it refuses to run until you mark the world as a test world:

```
/tag @s add showcase
```

| Argument | Default | Description |
|---|---|---|
| `instance` | | Instance id from `list_instances`. |
| `blocks` | | 1 to 40 blocks as in `/setblock`, e.g. `minecraft:furnace[facing=south,lit=true]`. Use `minecraft:air` for an empty stage. |
| `commands` | none | Commands to run after placing. `{0}` is the position of the first block, `{1}` the second, and so on. |
| `angle` | `20` | Turns the camera around the stage in degrees, `180` shows the back. |
| `height` | `1` | Height of the tallest thing on the stage, 1 to 8 blocks. |
| `ticks` | `0`, or `3` with `commands` or `item` | Game ticks to run before the first screenshot. |
| `frames` | `1` | Number of screenshots, up to 12, joined into one image. |
| `intervalTicks` | `10` | Game ticks between frames. |
| `item` | none | Shows the stage in first person with this item in the hand. |
| `use` | `false` | Holds right click with the item, [needs a patch](#right-click). |

The game is frozen and only moves by the ticks you ask for, so animations and particles come out the same every time.

### Right click

HMC-Specifics ignores mouse buttons, so `use` (and `press_key` with `mouse.left` or `mouse.right`) does nothing with its
released jars. [This patch](patches/hmc-specifics-26.1-mouse-buttons.patch) fixes it for Minecraft 26.1:

```sh
cd hmc-specifics
git apply ../patches/hmc-specifics-26.1-mouse-buttons.patch
cd versions/26_1
./gradlew build
```

Put the `-release.jar` for your modloader from `build/libs` into your mods folder instead of the released one.
`launch_client` always installs the released jar, so this only works for games you start yourself.

### Known limitations

- It reports that a block changed after it was placed, but not into what.
- Particles and wide models that leave the stage are cropped.
- The world is not restored: you stay in spectator mode at the stage.
- The camera assumes a 16:9 window, narrower ones can cut off the sides.

## Other tools

| Tool | Description |
|---|---|
| `launch_client`, `start_server`, `stop_instance` | Install, start and stop clients and servers. |
| `list_instances`, `instance_log` | Running games and their logs, optionally filtered by a regex. |
| `get_screen`, `click`, `set_text`, `press_key` | Read and use the current screen. |
| `get_state`, `wait_for` | Position, health, dimension and more, or wait for a state or log line. |
| `chat`, `game_command`, `server_command` | Send chat messages and commands. |
| `connect`, `disconnect` | Join or leave a server. |
| `list_profiles`, `create_profile`, `delete_profile` | Separate game directories, needed to run several clients at once. |
| `hmc`, `hmc_job` | Run any [HeadlessMc](https://github.com/headlesshq/headlessmc) command, such as `mod search sodium`. |

The [headlessmc-mcp README](https://github.com/headlesshq/headlessmc-mcp#readme) explains these and the configuration in detail.

## Credits

Most of the code comes from [headlessmc-mcp](https://github.com/headlesshq/headlessmc-mcp) by okafke and the HeadlessMc
contributors, taken at commit [`a4242fd`](https://github.com/headlesshq/headlessmc-mcp/commit/a4242fd). Added here: the `showcase` tool
(`ShowcaseTools.java`, `Stage.java`), the mouse button patch and faster log reading. Left out: the native executables, npm packages, agent
plugins and release automation.

[MIT License](LICENSE), like the original. Not affiliated with headlesshq, and not an official Minecraft product.
Not approved by or associated with Mojang or Microsoft.
