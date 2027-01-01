# The backup zip

Automatic backup, Save a copy and Restore all use one kind of zip. Its name is `unstrap-backup-YYYY-MM-DD.zip` (older
ones start with `OpenStrap-backup-`).

## What's in it

| File | What it holds |
| --- | --- |
| `*.csv` | One file for each table of your data. The first line names the columns. |
| `settings.json` | Your choices about yourself and the app. No strap key, no Zepp sign-in. |
| `manifest.json` | What the zip holds. Zips made before unstrap wrote it don't have it, and still restore. |

CSV cells are separated by commas. A cell with a comma, a quote or a line break is wrapped in quotes, and a quote
inside it is doubled. An empty cell means no value. Times are given in seconds since 1970 UTC, most with the same time
written out beside it as ISO 8601.

## manifest.json

```json
{
  "format": 1,
  "app": "3.2.0",
  "database": 34,
  "made": "2026-11-13T09:00:00Z",
  "tables": [
    {"file": "heart_rate.csv", "columns": ["..."], "rows": 1440}
  ]
}
```

- `format`: the version of this format.
- `app`: the unstrap version that wrote the zip.
- `database`: that version's database version.
- `made`: when the zip was written, UTC.
- `tables`: each CSV file, with its columns in order and how many rows it has, not counting the first line.

## weigh_in.csv

One row for each weigh-in, from database version 34 on. `source` is 0 for one you typed and 1 for one read from Health
Connect, whose app is in `origin`. `updated_ms` is in milliseconds. A row with `deleted` 1 was removed in unstrap and is
kept so that it doesn't come back. A backup without this file has only the weight in `settings.json`, which becomes the
first weigh-in on restore.

## What stays the same

- Columns are added at the end of a file.
- A column is never renamed, and its name is never reused for something else.
- `format` goes up when a column or a file goes away.

So a reader should find columns by name and skip the ones and the files it doesn't know.

## Reading from the strap again

The strap keeps its history after a sync has read it (tested on firmware 3.27.0.1): asked for the same days again,
it still holds them.
