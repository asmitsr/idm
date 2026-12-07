# IDM picture pets: the pet-pack format

A picture pet is a **pet pack**: one `pack.json` plus PNG (or WebP) sprite sheets, zipped. The format is dsh-Go's
schema 1, so their packs import into IDM unchanged and IDM packs open in dsh-Go. IDM adds one optional
`"antigem"` block (dsh-Go ignores unknown keys). Codex pets (`pet.json` + one atlas) import too.

The pet's brain is the same for every pet: drag and fling, tap, double-tap, the long-press menu and glance, the waiting
badge, sleep, and the agent's state. A pack only says which picture shows when.

Ways to get one:
- **Settings → Pets → Import a pack**: a `.zip` (dsh-Go pack or Codex pet).
- **Settings → Pets → Make one with AI**: starts a chat; the agent uses `pet_mcp` (turn on the "Pets" MCP preset on
  that agent's MCP page).
- **pet_mcp** from any agent: `pet_create`, `pet_update`, `pet_import`, `pet_export`, `pet_preview`, `pet_play`…

## Zip layout

```
my-pet.zip
├─ pack.json
├─ idle.png
└─ working.png
```
`pack.json` at the root or inside one folder. Only `pack.json` and the sheets it names are read.

Limits: zip ≤ 64 MB, ≤ 96 MB unpacked, ≤ 512 files; `pack.json` ≤ 512 KB; ≤ 96 sheets, each ≤ 12 MB and ≤ 4096 px per
side (≤ 24 MB decoded); ≤ 4096 frames; ≤ 256 animations.

## pack.json (schema 1)

```json
{
  "schema": 1,
  "id": "bun",
  "name": "Bun",
  "author": "Me",
  "license": "CC-BY-4.0",
  "source": "https://example.com/bun",
  "pixelArt": true,
  "scale": 1,
  "canvas": { "w": 32, "h": 32 },
  "anchor": { "x": 16, "baseline": 30 },
  "contentBox": { "x": 6, "y": 8, "w": 20, "h": 22 },
  "animations": {
    "idle": {
      "sheet": "idle.png", "frameW": 32, "frameH": 32, "cols": 4,
      "box": { "x": 0, "y": 0, "w": 32, "h": 32 },
      "frames": [ { "i": 0, "ms": 300 }, { "i": 1, "ms": 300 }, { "i": 0, "ms": 300 } ]
    }
  },
  "states": { "idle": ["idle"] }
}
```

| Field | Meaning |
|---|---|
| `canvas` | The art grid in art pixels. |
| `anchor` | `x` body centre (mirror axis), `baseline` feet line. |
| `contentBox` | The idle body box: decides the pet's size (drawn about 53 dp tall at size 1) and the default touch area. |
| `scale` | Sheet pixels per art pixel (a 5× export has `scale: 5`). |
| `pixelArt` | `true`: drawn with sharp whole pixels; `false`: smooth scaling. |
| `animations.*` | `sheet`, cell `frameW`/`frameH`, `cols` per row, `box` (where a cell sits on the canvas, art px), `frames` `[{i, ms}]` (cell index, time), `loop` (default true). A cell index may repeat: store a held pose once. |
| `states` | state → `[animation, …]`; `idle` is required, the rest optional. |
| `tiers` | `{"working": [{"min": 3, "anim": "building"}, {"min": 1, "anim": "typing"}]}`: busier pictures for more running chats / subagents. |
| `bonus` | `state → {anims, chance}`: a clip when the state starts (`chance: 1` = always: an intro). |
| `idlePool` | `{anims: [{anim, ms, weight}]}`: idle extras (IDM plays them on the pet's own idle tricks). |
| `reactions` | `tapLeft`, `tapRight`, `tickle`, `annoyed`, `drag` → animation (or a list, or `tickle2`, `tickle3` keys). |
| `roam` | `{anim, faces: "left" \| "right" \| "front"}`: the walking picture and which way the art faces. |
| `timings` | `minDisplay`, `autoReturn` (state → ms), `playMs` (animation → ms), `wakeMs`. |
| `hitBoxes` | `default`, `wide`, `sleeping`, `byAnim` boxes (art px) for touches over other apps. |

### States

| State | When |
|---|---|
| `idle` | nothing runs (holds still after the user's "goes still after" time) |
| `thinking` | an agent works, no tool yet |
| `working` | tools run / the reply streams; tiers by running chats (1 / 2 / 3+) |
| `juggling` | subagents run (tiers 1 / 2+) |
| `sweeping` | context compaction |
| `notification` | a chat waits for the user (approval or question) |
| `attention` | a turn finished (one-off) |
| `error` | a turn failed (one-off) |
| `sleeping` / `waking` | asleep / just woken (one-off) |
| `carrying` | reserved |

Priority: error > notification > sweeping > attention > juggling = carrying > working > thinking > idle = waking > sleeping.
A missing state borrows a related one (juggling → working → thinking; notification → attention), then idle.

## The "antigem" block

```json
"antigem": {
  "version": 1,
  "emoji": "🐰", "tag": "A hoppy rabbit", "about": "…",
  "treat": "🥕",
  "special": { "name": "Binky", "emoji": "✨", "anim": "binky", "line": "Boing!" },
  "moves": { "dance": "dance", "eat": "munch", "wave": "wave", "love": "hearts", "dizzy": "dizzy", "angry": "huff" },
  "lines": { "hello": ["Hop hop!"], "work": ["On it!"], "done": ["Done!"], "waiting": ["{chat} needs you!"], "name": ["I'm Bun 🐰"] },
  "motion": { "bob": 0, "breathe": 0, "squash": 0.5, "tilt": 0.7, "spin": false, "shadow": 0, "size": 1 },
  "events": { "munch": [ { "frame": 3, "fx": "hearts", "count": 3, "haptic": "light", "say": "Yum" } ] },
  "looks": [ { "name": "Night", "hue": 200, "sat": 0.8, "bright": -0.1, "contrast": 1 } ]
}
```

- **moves**: IDM's own moves and moods → animations (`dance`, `special`, `eat`, `wave`, `hop`, `spin`, `yawn`,
  `look`, `love`, `happy`, `surprised`, `dizzy`, `angry`).
- **lines**: speech per moment (`hello`, `name`, `tap`, `work`, `done`, `waiting` with `{chat}`, `error`, `wake`, `grab`,
  `fling`, `ouch`, `dizzy`, `angry`, `dance`, `eat`, `special`, `nap`, `bye`); `{name}` is the pet's name.
- **motion**: IDM's body motion on top of the pictures (0 = off). Without it, a pack whose idle is one picture gets
  bob, breathing and a shadow; an animated pack gets light squash and tilt only.
- **events**: effects, haptics or a line when an animation reaches a frame (`fx`: `hearts`, `sparkles`, `z`).
- **looks**: colour versions made with a colour filter (no extra pictures, no extra memory).

## How IDM plays it (and saves battery)

- At import the pack is **baked** once: every cell trimmed to its pixels, identical pictures stored once (across
  animations), smooth art scaled to what this phone shows at the chosen size, and each animation packed into atlas
  pages. Repeated frames in a row merge. Baked again only when the pet size changes a lot.
- Small packs stay fully loaded; big ones keep idle loaded and the rest within 12 MB, decoding the next likely
  animation early (an agent starts → thinking / working). On Android 8+ the pages are GPU bitmaps.
- The pet redraws only when its picture changes; between changes nothing runs. Idle holds a still frame after the
  "goes still" time; busy states follow **Settings → Pets → Picture pets while an agent works** (Full / Calm / Still).
- Battery Saver, Android's "Remove animations" and a hot phone mean still pictures.
- Over other apps the window is only as big as the body, grown toward where the current picture reaches, and taps
  count only on the body.

## Licences

Show who made a pack (`author`, `license`, `source`). Only share packs you have the right to share.
