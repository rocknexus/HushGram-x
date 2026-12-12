# HushGram-X features

[HushGram](https://github.com/SysAdminDoc/HushGram) with extra features added on top. This page only
lists what HushGram-X adds; everything HushGram itself does is in [README.md](README.md).

| Feature | Since | In short |
| --- | --- | --- |
| [Pin people on the share sheet](#pin-people-on-the-share-sheet) | 1.0.0 | Long press someone to keep them at the top, marked with a small pin |
| [HushGram-X features in settings](#hushgram-x-features-in-settings) | 1.1.0 | One settings section for everything on this list |
| [Find in GIF search](#find-in-gif-search) | 1.1.0 | Open Instagram's GIF search on a comment GIF's name |
| [Messages sent with reels](#messages-sent-with-reels) | 1.1.2 | See what someone wrote with a reel while you watch it |
| [Video frame in a photo comment](#video-frame-in-a-photo-comment) | 1.2.0 | Comment with the video's current frame, cropped, zoomed or turned |

**Install:** in Morphe Manager, go to **Sources > + > Remote** and add `github.com/rocknexus/HushGram-x`,
or get `hushgram-x-<version>.mpp` from [Releases](https://github.com/rocknexus/HushGram-x/releases)
and add it under **Sources > + > Local**. Use it as your only Instagram source.

<details>
<summary><b>Versions</b></summary>

| HushGram-X | Based on HushGram | Instagram |
| --- | --- | --- |
| 1.2.0 | 0.0.23 | 457.0.0.55.73 |
| 1.1.2 | 0.0.23 | 457.0.0.55.73 |
| 1.1.1 | 0.0.23 | 457.0.0.55.73 |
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

## Messages sent with reels

When someone shares a reel in a chat with a message, that message shows in a card at the top of the
reel while you watch it from the chat, including as you swipe through the chat's reels.

<details>
<summary>Details</summary>

- **Which message:** the one the reel's sender wrote with it, sent right after the reel (within a
  minute) or just before it (within 10 seconds). A reel shared without a message shows no card.
- **How it finds the message:** when you tap a reel in a chat, HushGram-X copies the chat's loaded
  messages into memory (never to storage), pairs each reel with its sender's message next to it, and
  matches the reel playing to that copy by the reel's media, or by the chat message it came with.
  The copy is replaced at your next tap.
- **History:** 1.1.0 and 1.1.1 found no message on Instagram 457; 1.1.2 reads it from the copy of
  the chat instead.
- **Checking it:** HushGram's hook status for Swipe through a chat's reels counts each copy taken,
  each card shown, and each reel page with no message or with a reel it couldn't read.
- **Use it:** tap the card to read a long message in full, tap again to fold it, or press and hold to
  copy it. If "Messages after a reel" is on, its banner skips the message already in the card.
- **Needs:** the **Swipe through a chat's reels** patch, which this feature is part of. Turn on its
  switch under Messages to scroll through a chat's reels. This one is on by default; its switch is in
  HushGram settings > HushGram-X features.
- **Code:** `extensions/instagram/.../direct/ChatReelsNotice.java` (the parts marked HushGram-X) and
  the `textOf` bridge in `patches/.../direct/reels/SwipeChatReelsPatch.kt`.

</details>

## Video frame in a photo comment

Open the comments under a video and tap the photo button in the comment box. Pick **This video's
frame** to grab what the video shows right then, edit it, and tap **Use** to add it to your comment
like a photo from your gallery. **Photo from your gallery** opens Instagram's gallery as usual.

<details>
<summary>Details</summary>

- **Editor:** drag the frame's corners or edges to crop, pinch to zoom and turn, drag to move, and
  double tap to zoom in or back out. Buttons turn it a quarter, flip it, pick a crop shape (Free,
  Square, 4:5, 16:9, 9:16), zoom in and out, and reset.
- **Where:** only where Instagram shows the photo button, which the video's owner decides. With no
  video on screen the button opens the gallery straight away.
- **Sending:** the photo goes up the stock way, as a photo comment, so nothing goes anywhere new.
  The edited frame is kept in Instagram's cache (the newest 5), not in your gallery.
- **Needs:** the **Save comment photo** patch, which this feature is part of. On by default; the
  switch is in HushGram settings > HushGram-X features.
- **Code:** `extensions/instagram/.../comment/FrameComment.java`, `FrameEditor.java` and
  `patches/.../misc/comment/CommentFrameDiscovery.kt`.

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
