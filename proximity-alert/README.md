# Proximity Alert (Fabric, Minecraft 26.1.2)

A client-side Fabric mod that plays an audible ding when a non-whitelisted player enters your alert radius.

## Behavior

- Default alert radius: **100 blocks**.
- Scans nearby client-visible players twice per second.
- Whitelisted/trusted player names are ignored.
- Alerts once when an untrusted player crosses into the radius.
- Uses a 5-block reset buffer: after being alerted, that player must move beyond `radius + 5` before a new approach can alert again.
- Plays the vanilla note-block pling and posts the player's name and approximate distance in chat.
- Whitelist, radius, and snooze expiration persist in `.minecraft/config/proximity-alert.properties`.
- Completely client-side: the server does not need this mod installed.

## Commands

- `/alert whitelist add <player>`
- `/alert whitelist remove <player>`
- `/alert whitelist list`
- `/alert snooze <time>` — examples: `30s`, `10m`, `2h`, `1d`
- `/alert unsnooze`
- `/alert radius <blocks>` — 1 to 512
- `/alert status`

The commands are nested under `/alert` intentionally so they do not collide with Minecraft's existing server `/whitelist` command.

## Important limitation

This only detects players the server has actually sent to your client. It cannot reveal players outside normal client tracking/view distance or players intentionally hidden by server-side systems.

## Build requirements

Minecraft 26.1 requires **JDK 25**. This project targets:

- Minecraft `26.1.2`
- Fabric Loader `0.19.3`
- Fabric API `0.155.2+26.1.2`
- Fabric Loom `1.17-SNAPSHOT`

These versions match Fabric's official 26.1.2 example project at the time this project was created.

### Build in IntelliJ IDEA

1. Install JDK 25.
2. Open this folder as a Gradle project.
3. Let Gradle sync/download dependencies.
4. Run the Gradle `build` task.
5. The built mod JAR will be in `build/libs/`.
6. Put that JAR and Fabric API in your Minecraft `mods` folder.

## Config file example

```properties
radius=100
snoozedUntilEpochMs=0
whitelist=friendone,friendtwo
```

Names are matched case-insensitively.

## Escalating proximity alarm

The audible warning now repeats while an untrusted player remains inside the configured radius and becomes faster/higher-pitched at close range:

- over 35 blocks: every 1.6 seconds
- 25-35 blocks: every 1.1 seconds
- 15-25 blocks: every 0.7 seconds
- 8-15 blocks: every 0.4 seconds
- 4-8 blocks: every 0.25 seconds
- under 4 blocks: every 0.15 seconds

The scan loop runs every 2 client ticks so the close-range alarm can actually reach those faster cadences.

### Server tracking distance limitation

This mod is client-side. If a server only sends another player's entity to your client at about 37 blocks, the mod cannot detect that player at 100 blocks even when the configured radius is 100. The alarm uses the player's actual distance as soon as the server exposes the player, so a player first appearing at 20 blocks immediately gets the 20-block urgency rather than starting at the slowest warning.
