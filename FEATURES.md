# HushGram-X features

[HushGram](https://github.com/SysAdminDoc/HushGram) with extra features added on top. This page only
lists what HushGram-X adds; everything HushGram itself does is in [README.md](README.md).

| Feature | Since | In short |
| --- | --- | --- |
| [Pin people on the share sheet](#pin-people-on-the-share-sheet) | 1.0.0 | Long press someone to keep them at the top, marked with a small pin |
| [HushGram-X features in settings](#hushgram-x-features-in-settings) | 1.1.0 | One settings section for everything on this list |
| [Find in GIF search](#find-in-gif-search) | 1.1.0 | Open Instagram's GIF search on a comment GIF's name |

**Install:** in Morphe Manager, go to **Sources > + > Remote** and add `github.com/rocknexus/HushGram-x`,
or get `hushgram-x-<version>.mpp` from [Releases](https://github.com/rocknexus/HushGram-x/releases)
and add it under **Sources > + > Local**. Use it as your only Instagram source.

<details>
<summary><b>Versions</b></summary>

| HushGram-X | Based on HushGram | Instagram |
| --- | --- | --- |
| 1.1.0 | 0.0.23 | 457.0.0.55.73 |
| 1.0.0 | 0.0.23 | 457.0.0.55.73 |

</details>

## Pin people on the share sheet

Long press anyone in the share sheet's grid and pick **Pin to the top**. Pinned people stay at the
top, in the order you pinned them, with a small pin in the corner of their picture.

<details>
<summary>Details</summary>

- **Unpin:** long press them again and pick **Unpin from the top**, or untick them in
  HushGram settings > HushGram-X features > **Pinned people on the share sheet**.
- **Needs:** the **Hide group buttons on the share sheet** patch, which this feature is part of.
- **Saved:** on your phone only, separately for each Instagram account. Pausing HushGram puts the
  share sheet back to Instagram's order and keeps your pins.
- **Limits:** the pin icon shows right away, but a new pin moves up the next time the share sheet
  opens. Someone only moves up if Instagram shows them in the share sheet's suggestions, and search
  results aren't reordered.
- **Code:** `extensions/instagram/.../share/SharePins.java`, `PinBadge.java` and
  `patches/.../share/SharePinsTargets.kt`.

</details>

## Find in GIF search

Press and hold a comment with a GIF and pick **Find in GIF search**. Instagram's own GIF search opens,
already searched for that GIF's name, so you can send it or one like it.

<details>
<summary>Details</summary>

- **Search term:** the GIF's name as Instagram keeps it, without Giphy's "GIF by …" ending, or the
  creator's name when the GIF has no other name. A GIF with no name gets no row.
- **Sending:** a GIF you pick is sent the stock way, as a new comment (or as a reply if you'd already
  tapped Reply). Only Instagram's own GIF search is used, so nothing goes anywhere new.
- **Needs:** the **Save comment photo** and **Copy comment** patches, which this feature is part of.
  On by default; the switch is in HushGram settings > HushGram-X features.
- **Code:** `extensions/instagram/.../comment/CommentGifSearch.java` and
  `patches/.../misc/comment/CommentGifSearchDiscovery.kt`.

</details>

## HushGram-X features in settings

HushGram settings open with a **HushGram-X** group holding the settings for the features on this
page, and only those. HushGram's own settings follow it unchanged.

<details>
<summary>Details</summary>

- **Shows:** only when a HushGram-X feature's patch is selected.
- **Code:** `extensions/instagram/.../settings/HushGramXCategory.java` and the `HUSHGRAM_X` group in
  `CategoryGroups.java`.

</details>
