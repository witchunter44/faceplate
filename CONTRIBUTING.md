# Contributing

Bug reports, faceplates and code are all welcome.

## Something does not work

[Open an issue](https://github.com/witchunter44/faceplate/issues/new/choose). The most useful things to write down: the phone and its Android version, the format of the file, and what you did just before. If one file will not play, say which program made it. Please do not attach music that is not yours to share.

## You have drawn a faceplate

Show it in [an issue](https://github.com/witchunter44/faceplate/issues/new/choose), so that others can use it. GitHub does not take `.faceplate` files, but they are ordinary ZIP files: change the ending to `.zip` and attach that.

Only your own drawings, please: no logos, characters or skins made by somebody else. Say what others may do with it; CC0, like the built-in ones, is the simplest.

[Drawing a faceplate](docs/DRAWING.md) explains the rest.

## Code

[Building Faceplate](docs/BUILDING.md) says how to set things up, run the tests and add an element to the panel. A few rules of the house:

- **No access to the internet, no ads, no tracking.** Changes that need any of these will not be taken.
- **Every faceplate has to keep working.** Old `.faceplate` files and templates open in new versions. New things in `layout.json` need a sensible default, and new colours on the map go at the end of the list.
- **The app is in English**, in plain words.
- **Run the tests** that your change touches, and say in the pull request which ones and on what device.
- For anything big, open an issue first, so that no work is wasted.

Your changes are published under the same licence as the rest: [GPL 3.0 or later](LICENSE) for code, CC0 for faceplates and templates.
