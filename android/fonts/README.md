# Sloop Circuit SemiBold

[Display face for the app](../src/main/res/font/pixel.ttf), 600 weight. This is a local derivative of [Pixelify Sans](https://github.com/google/fonts/tree/main/ofl/pixelifysans) by Stefie Justprince. Copyright 2021 The Pixelify Sans Project Authors. The font remains under the [SIL Open Font License 1.1](../src/main/res/raw/pixel_license.txt). The complete upstream notice and license ship in the APK as `R.raw.pixel_license`.

The base file is Pixelify Sans 1.000, [Google Fonts source metadata](https://github.com/google/fonts/blob/main/ofl/pixelifysans/METADATA.pb), upstream commit [39df74ab](https://github.com/googlefonts/Pixelify-Sans/tree/39df74aba80df8157546034b878e8be1eb565ced). The input SHA-256 is `9ba86cd010a4de309d263ceff8e8044092c9db7efda869620cb9ff1c4389e8a5`.

## Changes in 1.001

* Made a static instance at weight 600 and renamed the family, PostScript name and version.
* Added missing Cyrillic capital О (U+041E) and П (U+041F) mappings to existing O and Π outlines of the same dimensions.
* Swapped the character mappings of Cyrillic К (U+041A) and Ќ (U+040C) to put the acute accent on Ќ.
* Preserved the upstream outlines at the selected weight and the original copyright and license metadata.

Both Unicode subtables cover the Russian alphabet in both cases, including Ё and ё, plus Latin A–Z, a–z and digits 0–9. Render icons such as play and check marks with app drawables or system fallback. Use `getResources().getFont(R.font.pixel)` at its intrinsic weight. At 16 sp the Russian label «В одно касание» needs approximately 126 dp before padding or icons at default font scale.

## Rebuild

The app builds from the bundled static file without a font-generation step. To reproduce it, save [the original variable font](https://raw.githubusercontent.com/google/fonts/main/ofl/pixelifysans/PixelifySans%5Bwght%5D.ttf) separately, then run the following with fontTools 4.67.0 from the repository root. The script checks the source digest before transforming the font.

```sh
python android/fonts/derive.py /path/to/PixelifySans-variable.ttf /tmp/sloop-circuit.ttf
```

The checked output SHA-256 is `b407501bd2a8c22b78f4c34aae393c8d6861706eb429ef31199cc2a382ff1277`.

