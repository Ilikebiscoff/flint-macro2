# Flint Macro

A Fabric client mod for Minecraft 26.4.x that mines gravel for flint, using real rotations and the normal attack key.

## Install

Put `flint-macro.jar` from the [latest release](https://github.com/Ilikebiscoff/flint-macro2/releases/latest) in your `mods` folder, along with [Fabric API](https://modrinth.com/mod/fabric-api).

## Keys

| Key | Does |
|---|---|
| G | Macro on/off: walks your path and mines the gravel along it |
| N | Legit nuker on/off: mines all visible gravel in reach while you move |
| H | Start/stop recording a path by walking it |
| J | Add a waypoint where you stand |
| K | Clear the path |

You can change them in Controls, under Miscellaneous.

## Updates

The mod checks this repo's latest release when the game starts and installs a newer one after you close the game.
To turn that off, set `"enabled": false` in `config/flintmacro_updater.json`.

To release a new version, raise `mod_version` in `gradle.properties` and push to `main`.

Many servers ban macros and nukers. Use it where they are allowed.
