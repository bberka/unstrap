# Components

The shared parts every unstrap screen is built from, and the rules they follow. The code is in `app/src/main/kotlin/org/openstrap/app/ui/glow/`. Use a part from here before you draw a new one. Exact measurements live in each part's `Spec` object, so change them there.

## The look

- **Lit from one edge.** A hero card's lit edge follows the time of day. The light stays inside the card.
- **One white thing on a screen:** the main tap. Everything else is dark. A detail page's picked day and picked range are the exception.
- **Only cards are squircles.** Buttons, chips, icon tiles and day chips are pills or circles.
- **Colours** come from `MetricColors`. [detail-rules.md](detail-rules.md) lists them.
- **No blur** except the tab bar's.
- **Dots** only count things or show progress to a goal, on cards. Detail and live screens have none.
- **Settings are calm:** black pages, grouped panels, and sheets with Cancel and Save.

## Spacing

Gaps come from `Space` in `ui/theme/Scale.kt`: 2, 4, 8, 12, 16, 20, 24 and 32 dp. Pick by what the gap sits between: the smaller step for things that belong together, the larger for separate parts.

- 1 dp is for hairlines and borders only.
- A card, panel or list pads itself with `Inset.card`: 16 plus 15% of its corner, about 22 to 26 dp.
- `SpaceLiteralTest` fails on any other number. A measurement that has to be off the scale goes in that test's `measured` list with its reason.

## Corners

From `Corner` in `ui/theme/Scale.kt`:

| Token | Corner | For |
|---|---|---|
| `Card` | 36% of the shorter side, at most 64, smoothing 65 | Every card |
| `Sheet` | 32, top only | Bottom sheets |
| `Menu` | 24 | The small menu beside what opened it |
| `Inner` | 16 | A map or a tile inside a card |
| `Chip` | 10 | A tappable label or a field inside a row |
| `Pip` | 4 | Colour swatches and chart columns |
| `Pill` | Full | Icon tiles, icon buttons, day chips, bars |

## The parts

| Part | Use it for | Rules |
|---|---|---|
| `HaloPage` | The page frame | One column, 16 from the screen's edges, one gap between blocks, the same header everywhere |
| `HaloCard` | Heroes, tiles, strips and panels | One corner rule, one padding rule, one gap |
| `HaloTitle` | Titles of cards and groups | Text on the left, note on the right, and what trails it at the end |
| `HaloRow` | Every list | At least 56 tall. The named rows in `HaloRows.kt` only fill different slots of it |
| `HaloNote` | Explanations, footnotes and caveats | |
| `HaloButton`, `HaloIconButton`, `ButtonPair` | Every tap | A variant and a size. One `Primary` on a screen |
| `HaloFigures` | Up to three numbers side by side | Each value over its label |
| `HaloBigNumber` | The one big number of a screen | |
| `HaloChip`, `HaloTag`, `GlowSegments` | Small labels | A chip is tappable, a tag only says something, segments pick one of a few |
| `HaloStepper` | A number between minus and plus | Large in a sheet, small in a row |
| `HaloSheet` | Bottom sheets | A title, an optional note, content, and one button or a pair |
| `HaloBanner` | News | Only when there is news, with at most one action |
| `HaloProgress`, `HaloTile` | Bars, segments, rings and icons on a circle | Charts stay in the chart kit |

The debug app's component gallery shows them all.
