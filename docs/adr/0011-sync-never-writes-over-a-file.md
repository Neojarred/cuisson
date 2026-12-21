# Sync never writes over a file

Several devices keep the same library through a folder on the user's own NAS, reached over
WebDAV. Each device adds files whose names are made from their contents, and nothing is ever
given new contents under an old name. A device publishes one list of everything it knows, and
every other device works out for itself what that changes.

The obvious design is one file per recipe, replaced when the recipe changes, with the server
refusing a write based on an old version. WebDAV has a header for exactly that and the servers
in people's homes do not honour it. We ran eight writers at once against Apache and several
got through the same condition in 60 rounds out of 60. The WebDAV library behind rclone does
not read the header at all. Writing to a temporary name and renaming does not help either,
since the standard tells servers to delete the old file before the rename. Either way one
person's edit disappears and nobody is told.

## What follows from it

- Two devices that changed the same recipe are told apart from one that is simply behind by
  counting each device's changes. No clock is asked. A phone with the wrong date would
  otherwise win every time.
- Two edits keep both. The more recently changed one stays and the other becomes a copy beside
  it, which is what restoring an Export File does too. An edit beats a deletion.
- A deletion only covers what the deleting device had in front of it. If someone cooked the
  recipe or added a line to the list on another phone, and that had not arrived, it stays,
  together with its cooking record, its Timeline and the lists it was on. Whatever order the
  phones sync in, they come out the same.
- A version that could not be sent, such as a photo the server refused as too large, counts for
  nothing elsewhere. Otherwise an older version on another phone would pass for a newer one.
- A recipe travels as several pieces: its words, its tags, where it is filed, and each picture.
  Tagging it on one phone while rewriting a step on another is then not a clash, and makes no
  copy.
- Nothing is ever concluded from a file that is missing. An unmounted disk shows an empty
  folder, and reading that as "all deleted" would empty every phone.
- Deletions have to be written down, and those notes stay for good.
- Old files stay in the folder. A deleted recipe's text remains on the NAS. Clearing it safely
  needs every device to have seen the change, and one may be in a drawer.
- What a device knows is written in pages of about a thousand records, beside a short list of
  them. Some servers refuse anything over 1 MB, a library of 2,000 recipes came to 893 KB in one
  file, and deletions are kept for good, so one file would stop working one day.
- A file that a device failed to write, or that another device could not read, is sent again by
  whoever has what was in it. A server that does not report file sizes cannot show a file cut
  short any other way.
- The same files would work in a folder that Syncthing or Nextcloud carries between devices.
  Only the WebDAV half of it is built.

## Considered and not chosen

- **The Export File as the thing that is synced.** Simple, and every change would send the
  whole library and leave two of them to merge with no record of what they last agreed on.
- **Locks.** Optional in WebDAV, missing on several servers, and left behind by a phone that
  loses its connection.
- **A service of ours in the middle.** See ADR-0001.
