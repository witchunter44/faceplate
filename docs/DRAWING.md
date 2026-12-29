# Drawing a faceplate

There are four ways, from the easiest to the one with no limits. They can be mixed: start with a drawing and finish it in the editor.

1. [Paint on a template](#1-paint-on-a-template) in any drawing program
2. [Print it and use pens](#2-on-paper)
3. [Change a ready one in the app](#3-in-the-app)
4. [Put together a `.faceplate` file by hand](#4-the-file)

A classic `.wsz` skin can be opened as it is: Menu, Change faceplate, Import a file.

---

## 1. Paint on a template

Take the templates from [docs/templates](templates), or save them in the app: Menu, Change faceplate, Draw your own, Get template.

| Sheet | What it is for | Files |
|---|---|---|
| **1 Panel** | the whole face. **This one is enough** | [1080 x 1920](templates/sheet1-panel.png), [270 x 480 for pixel art](templates/sheet1-panel-small.png) |
| 2 Pressed | the same face with every button held down, every lamp lit and every slider full; at the bottom, the digits of the clock | [large](templates/sheet2-pressed.png), [small](templates/sheet2-pressed-small.png) |
| 3 Letters | your own alphabet | [large](templates/sheet3-letters.png), [small](templates/sheet3-letters-small.png) |
| 4 Map | where things are and what shape they have | [large](templates/sheet4-map.png), [small](templates/sheet4-map-small.png) |

Paint over the light blue lines, save as PNG, and add the picture in the app with **Add drawing**. You see the result at once, before you save it.

**Good to know**

- **Keep the size of the picture**, or at least its proportions. No cropping, no margins.
- Blue lines that show through disappear by themselves.
- **You need not paint everything.** Places left empty look as in Deck 2000, or, if you choose *In my colours*, get simple buttons in the colours that you used.
- Whatever moves is drawn by the app, so leave it out: no song title, no clock, no spectrum. On sheet 1 paint those displays empty, buttons not pressed, lamps dark, slider tracks empty and *without knobs*.
- Labels of buttons (EQ, SHUFFLE, LIBRARY) are part of your picture. In any language.
- The list grows with the screen: the middle of the list area is repeated, mirrored, so its pattern should not have an obvious beginning. A frame painted at its top and bottom is recognised and drawn once.

### The strip at the bottom of sheet 1

Nine squares for colours. Paint each one all over with a single colour:

| Square | Colour of |
|---|---|
| LIST | text in the playlist and in other lists |
| FAINT | less important text |
| NOW | the track that plays |
| PICK | the background of a chosen line |
| SCREEN | text on the display |
| LAMP | lamps, and the light around switched-on buttons |
| LOW, MID, HIGH | the spectrum and the sliders, from quiet to loud |

Next to them are three **knobs**: for the position in the track, for volume and balance, and for the equalizer.

A square left empty is worked out from the rest. If a colour cannot be read on your background, the app makes it lighter or darker until it can.

### Your own alphabet

On sheet 3 every letter stands on the line, and there is room under it for tails (g, j, p). Letters end up **half as large** as you paint them. Drawn in one dark colour, they take the colour of the text around them; drawn in several, they keep yours. Letters you skip come from a ready font.

You can also use any TTF or OTF font: choose it under *Fonts*, separately for the title, the clock and the lists.

### Moving things and giving them other shapes

On sheet 4 every thing has its own colour, and the sheet arrives painted with the usual layout. A round Play button in the corner is a round spot in the colour of Play, in the corner. Then paint sheet 1 to match.

- Draw **without smoothing** (a pencil, not a brush) and pick colours from the sheet itself: the exact colour is the name of the thing.
- Something that is not on the map is not on the panel. What it did can still be found in the menu, except for sliders. Without a menu button, hold a finger on the case or on a display to open the menu.
- A slider taller than it is wide becomes an upright one.
- Touch follows the shape that you painted.

If you made something that cannot be used any more, hold a finger on the Faceplate icon on the home screen and choose **Default faceplate**.

---

## 2. On paper

![A coloured sheet lying on a table, and the working player made from it](pictures/paper.jpg)

*This sheet and its photo were simulated on a computer to test the import.*

1. Print a sheet: [A4](templates/print-a4.pdf) or [Letter](templates/print-letter.pdf). The first page is enough.
2. Colour it in. Pens, markers, crayons, cut-out paper, anything that keeps to its place.
3. In the app: Draw your own, **Photograph paper**.

The app finds the four black corners, straightens the picture and evens out the light. So:

- all four corners have to be in the photo, clean and not covered by a finger;
- daylight is best; avoid your own shadow;
- strong colours survive better than pale ones: very light areas count as empty paper.

If the corners are not found, you can drag them into place yourself, also later with **Move corners**. Colours come out close to those on paper, but not the same.

The built-in faceplate Ballpoint shows what this can look like.

---

## 3. In the app

<img src="pictures/editor.png" width="270" alt="The editor with the Play button picked" align="right">

Menu, Change faceplate, the dots next to a faceplate, **Edit**. The built-in ones stay as they are: you save under a new name.

- **Things**: tap one, then drag it or pull it by its edges. The arrows move it by one unit, W and H change its size. *Hide* takes it off the panel, *Own picture* puts a picture of yours on it, *All things* is a list, also of those that are hidden.
- **Wipe a spot** paints a place over with what is around it, for instance a label that you do not want.
- **Colours**: turn the whole faceplate around the colour wheel, or change colours one by one.
- **Fonts**: your own for the title, the clock and the lists.

Two arrows at the top undo and redo.

**Sharing:** the same dots, **Save as a .faceplate file** puts everything into one file that you can send. Whoever opens it on their phone gets the faceplate. Fonts go with it, so check that their licence lets you pass them on.

---

## 4. The file

A `.faceplate` file is a ZIP with pictures and `skin.json`. Only `panel.png` and `skin.json` are required.

### Pictures

Everything is measured in **units**. The panel is 270 units wide; a picture may have 1, 2, 3 or 4 pixels per unit, the same in both directions.

| File | Size in units | What it is |
|---|---|---|
| `panel.png` | 270 x 446 | the face: player 172, equalizer 124, playlist title 18, list 96, playlist buttons 36, one under another |
| `pressed.png` | the same | the same, pressed and lit. Without it the app makes one |
| `strip.png` | 270 x 34 | the squares for colours and the knobs, as at the bottom of sheet 1 |
| `window.png` | 270 x 64, or that size times 2, 3, 4 | what menus, lists and other windows are made of: see below |
| `map.png` | 270 x 446 | touch areas, in the colours of sheet 4; needs `"shapes": true` |
| `bare.png` | 270 x 446 | the case with nothing on it. The editor shows it where you take something away |
| anything else | | films, alphabets, clock digits and fonts that `skin.json` names |

`window.png` contains, in this order, with positions in units:

| Piece | x, y, width, height |
|---|---|
| title bar | 0, 0, 270, 18 |
| body of the window (repeated downwards) | 0, 18, 270, 16 |
| button; pressed button | 0, 36, 48, 24; 50, 36, 48, 24 |
| background of a list or a text field | 100, 36, 48, 24 |
| lamp off; lamp on | 150, 36, 12, 12; 164, 36, 12, 12 |
| scroll bar thumb | 178, 36, 10, 24 |
| slider track; full track | 190, 36, 38, 9; 230, 36, 38, 9 |

Buttons and lists are stretched in the middle; 6 units at each edge keep their shape.

### skin.json

```json
{
  "format": 1,
  "name": "Night Bus",
  "author": "You",
  "license": "CC0-1.0",
  "fonts": {
    "display": { "file": "my.ttf", "size": 11 },
    "clock":   { "glyphs": "clock.png", "chars": "0123456789-: ", "widths": [14,14,14,14,14,14,14,14,14,14,14,5,14] }
  },
  "colors": { "text": "#C8E0FF", "peak": "#FFFFFF" },
  "spectrum": ["#0A3060", "#2070C0", "#80D0FF"],
  "frames": { "seek": { "file": "gauge.png", "count": 61 } },
  "layout": {
    "player": { "height": 182 },
    "elements": {
      "play":    { "x": 20, "y": 120, "w": 60, "h": 48 },
      "seek":    { "x": 6, "y": 21, "w": 92, "h": 92, "round": true },
      "balance": { "hidden": true }
    }
  }
}
```

| Field | Meaning |
|---|---|
| `fonts` | for `display` (title), `small` (small text on the display), `list`, `clock`. Either `file` and `size`, or `glyphs`: a picture with the letters side by side, `chars` in the same order and the `widths` of each. `tint`: use only the shape of the letters. `spacing`: units added between letters. `upper`: capitals only |
| `colors` | `text`, `dim`, `playing`, `selection`, `display`, `accent`, `low`, `mid`, `high`, and `peak` for the falling dots of the spectrum. They win over the squares in `strip.png` |
| `spectrum`, `curve` | colours of the spectrum and of the equalizer curve, from the bottom up |
| `frames` | **films**: pictures one under another, each as large as the element. For a slider, one for every position, from the lowest up. For `state`, any number that turns while the music plays, then one for pause and one for stop |
| `tile` | the list area is repeated as it is instead of mirrored |
| `shapes` | touch follows `map.png` |
| `layout` | only what differs from [layout.json](../skin/assets/layout.json), in the same shape |

### Elements

What each one is called and where it is by default can be read in [layout.json](../skin/assets/layout.json). `x` and `y` count from the corner of its part (`player`, `eq`, `listTitle`, `listBody`, `listFooter`); `"in"` moves it to another part.

| Field | Meaning |
|---|---|
| `x`, `y`, `w`, `h` | place and size in units |
| `hidden` | not on the panel |
| `vertical` | an upright slider |
| `round` | a slider that turns like a dial, from half past seven to half past four; a cover behind a round window |
| `pad` | units between the edge of a display and what appears in it, when its frame is painted as a part of it |
| `does` | what it does, when that is not what it is called: `{"kind": "button", "does": "play", ...}` under a new name gives a second Play button |

Besides the elements of `layout.json`, `does` understands `normalize` (even loudness) and `selectAll`, and lamps can show `mono` and `stereo`.

Elements that overlap are drawn larger first, so a small button may lie on top of a wide slider.

### Trying it out

Put the files in a ZIP (the files themselves, not a folder), rename it to `something.faceplate`, copy it to the phone and open it: Menu, Change faceplate, Import a file. If something is wrong with it, the app says what.

The programs that draw the built-in faceplates are in [tools/skins](../tools/skins), and are in the public domain, like the faceplates.
