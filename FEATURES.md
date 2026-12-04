# HushGram-X features

HushGram-X is [HushGram](https://github.com/SysAdminDoc/HushGram) with extra features added on top.
This list only covers what HushGram-X adds. Everything HushGram itself does is in [README.md](README.md).

Each release is published as `hushgram-x-<version>.mpp`. Add it to Morphe Manager under
**Sources > + > Remote** with `github.com/rocknexus/HushGram-x`, or download the `.mpp` from
[Releases](https://github.com/rocknexus/HushGram-x/releases) and add it under **Sources > + > Local**.
Use it as your only Instagram source.

## Versions

| HushGram-X | Based on HushGram | Instagram |
| --- | --- | --- |
| 1.1.0 | 0.0.23 | 457.0.0.55.73 |
| 1.0.0 | 0.0.23 | 457.0.0.55.73 |

## Features

### HushGram-X features in settings (1.1.0)

HushGram settings open with a **HushGram-X** group at the top, holding a **HushGram-X features**
section with the settings for everything on this list. HushGram's own groups follow it unchanged.

- **Where:** HushGram settings, first section. It only shows when a HushGram-X feature's patch is selected.
- **Code:** `extensions/instagram/.../settings/HushGramXCategory.java` and the `HUSHGRAM_X` group in `CategoryGroups.java`.

### Pin people on the share sheet (1.0.0)

Long press anyone in the share sheet's grid of people and pick **Pin to the top**. Pinned people
stay at the top of the share sheet, in the order you pinned them, and everyone else keeps
Instagram's order. Long press a pinned person and pick **Unpin from the top** to undo it.

- **Where:** part of the **Hide group buttons on the share sheet** patch, so keep that patch selected.
  HushGram settings > HushGram-X features > **Pinned people on the share sheet** lists your pins and
  unpins them.
- **Saved:** on your phone only, separately for each Instagram account. Pausing HushGram puts the
  share sheet back to Instagram's order and keeps your pins.
- **Limits:** a new pin moves up the next time the share sheet opens. Someone only moves up if
  Instagram shows them in the share sheet's suggestions, and search results aren't reordered.
- **Code:** `extensions/instagram/.../share/SharePins.java` and `patches/.../share/SharePinsTargets.kt`.
