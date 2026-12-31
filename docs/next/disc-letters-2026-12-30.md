# Letters and signs in disc subtitles, 30 December 2026

Branch `claude/disc-letters-179866187125122`, from main after the 1.0.499 release. Not released, not yet run on the
Fire TV itself.

## 1. What was wrong, and what is done

Subtitles from Blu-rays and DVDs are pictures. Text recognition (ML Kit) reads them, so they can be shown in the
viewer's own style. It knows words, but guesses at signs: `[wailing]` came back as `[wailingI`.

- **A second reader looks at each letter's shape** and at nothing else (`LetterReader`, `LetterSense`, `Strokes`; what
  it was taught is `res/raw/letters.bin`, 120 KB). `SecondLook` lays the two beside each other: the recognition decides
  about words, the shapes about signs. `PictureWords` then puts right what no shape can tell, such as `I`, `l` and `1`.
- **Where the two hardly agree** (under half), the recognition's own text is used as before, unless every letter is
  plain to see.
- **Where letters aren't plain to see** (one line in nine), the picture is read once more with its fainter strokes:
  thin letters fall apart on some DVDs.
- **Which languages:** English, French, German, Spanish, Italian, Portuguese, Dutch, Swedish, Norwegian, Danish,
  Finnish, Indonesian and Malay. Others are read as before.
- **A track that doesn't say its language** shows a line only if both read almost the same (90 %) and it looks like
  writing, or if they mostly do (70 %) and the recognition was confident of it.
- Also: letters that fade in are stretched to their full strength, and dark letters on a light box are turned round.
- How the subtitles look on screen stays as it is.

## 2. Counted

Made-up lines in 29 free fonts, drawn as a disc has them, each read by this app's own recognition on Android 11.
"Today" is 1.0.499. All right means every letter, sign and space. Straight and curly quotation marks, short and long
dashes, and ♪ and ♫ count as the same.

| Lines | | How many | All right, today → now | Letters wrong, today → now |
|---|---|---:|---:|---:|
| English, and every sign | Blu-ray | 15,031 | 76.3 → **98.4 %** | 4,750 → **243** of 203,566 |
| English, and every sign | DVD | 10,293 | 72.4 → **96.0 %** | 3,743 → **488** of 104,471 |
| 11 other languages | Blu-ray | 3,368 | 75.7 → **98.8 %** | 1,063 → **42** of 49,956 |
| 11 other languages | DVD | 1,684 | 76.0 → **96.9 %** | 519 → **49** of 24,978 |
| drawn another way | Blu-ray | 1,464 | 68.0 → **97.1 %** | 709 → **66** of 26,208 |
| drawn another way | DVD | 915 | 66.6 → **93.7 %** | 462 → **100** of 16,380 |
| names in other alphabets' letters | Blu-ray | 532 | 61.7 → **81.2 %** | 255 → **104** of 7,770 |
| names in other alphabets' letters | DVD | 266 | 62.0 → **77.1 %** | 128 → **69** of 3,885 |

- "Every sign" has lines for each of 179 letters and signs, common or not, so it is harder than any film.
- Of 33,553 lines, 7,809 were wrong and are now right; 102 were right and are now wrong.
- Of the 179 letters and signs, 11 were never right (`♪ ¼ ¾ º Ì Ï Ò Õ Œ ÿ` among them); now each is right at least
  sometimes.
- 27,000 right sentences in 13 languages stay as they are when the word rules go over them, but for 9 menu texts such
  as "ISO A0".

## 3. What still comes out wrong

Over all lines but the names, today → now. "Now wrong" is the share of all times the sign was there.

| Sign | Blu-ray | wrong | DVD | wrong | now wrong | read as |
|:-:|---:|---:|---:|---:|---:|---|
| · | 29 | 24 → 11 | 34 | 30 → 27 | 60.3 % | - 37, left out 1 |
| º | 37 | 37 → 19 | 38 | 38 → 15 | 45.3 % | ° 33, 9 1 |
| ¼ | 29 | 29 → 4 | 34 | 34 → 10 | 22.2 % | a 5, ½ 2, A 2, 4 2 |
| ¾ | 29 | 29 → 2 | 34 | 34 → 5 | 11.1 % | 4 3, A 1, , 1, % 1 |
| Ó | 29 | 17 → 3 | 34 | 24 → 4 | 11.1 % | ó 7 |
| \* | 319 | 32 → 25 | 270 | 41 → 35 | 10.2 % | left out 29, + 9, k 7, . 6 |
| ™ | 37 | 34 → 3 | 39 | 38 → 4 | 9.2 % | M 5, a 1, t 1 |
| ÿ | 29 | 29 → 1 | 34 | 34 → 4 | 7.9 % | ğ 3, y 1, ý 1 |
| ï | 53 | 36 → 4 | 42 | 20 → 3 | 7.4 % | i 6, Ï 1 |
| Î | 29 | 13 → 4 | 33 | 10 → 0 | 6.5 % | î 3, l 1 |
| \\ | 29 | 1 → 1 | 34 | 4 → 3 | 6.3 % | l 4 |
| ¥ | 29 | 12 → 1 | 34 | 17 → 3 | 6.3 % | Y 2, left out 1, 0 1 |
| / | 291 | 10 → 11 | 237 | 15 → 20 | 5.9 % | l 16, left out 8, 1 5, 4 1 |
| ½ | 66 | 54 → 3 | 73 | 53 → 5 | 5.8 % | 2 2, h 2, % 2, . 1 |
| î | 57 | 20 → 2 | 48 | 21 → 4 | 5.7 % | i 6 |
| Ö | 92 | 32 → 0 | 85 | 37 → 10 | 5.6 % | ö 5, Ò 2, Ó 1, 0 1 |
| © | 37 | 6 → 1 | 39 | 13 → 3 | 5.3 % | O 4 |
| ª | 29 | 25 → 0 | 33 | 24 → 3 | 4.8 % | ² 1, ° 1, left out 1 |
| Ò | 29 | 29 → 2 | 34 | 34 → 1 | 4.8 % | ò 2, ù 1 |
| × | 29 | 28 → 0 | 34 | 34 → 3 | 4.8 % | x 2, X 1 |
| Ø | 45 | 9 → 3 | 42 | 7 → 1 | 4.6 % | ø 4 |
| õ | 37 | 10 → 2 | 37 | 4 → 1 | 4.1 % | o 2, ö 1 |
| ì | 73 | 54 → 4 | 56 | 36 → 1 | 3.9 % | I 2, i 2, Ì 1 |
| } | 66 | 10 → 1 | 73 | 14 → 4 | 3.6 % | ) 5 |
| ³ | 29 | 25 → 0 | 34 | 29 → 2 | 3.2 % | ² 2 |
| Í | 29 | 6 → 1 | 34 | 6 → 1 | 3.2 % | I 2 |
| ♥ | 29 | 25 → 0 | 34 | 29 → 2 | 3.2 % | V 1, v 1 |
| Å | 157 | 72 → 2 | 133 | 40 → 6 | 2.8 % | A 5, Â 2, Ä 1 |
| ° | 157 | 21 → 0 | 141 | 32 → 8 | 2.7 % | º 7, 6 1 |
| ø | 193 | 31 → 3 | 155 | 28 → 5 | 2.3 % | o 5, Ø 1, a 1, e 1 |
| Ü | 66 | 2 → 0 | 70 | 2 → 3 | 2.2 % | Ú 3 |
| Ä | 91 | 20 → 0 | 65 | 18 → 3 | 1.9 % | À 2, Å 1 |
| ¢ | 29 | 0 → 0 | 33 | 1 → 1 | 1.6 % | C 1 |
| Õ | 29 | 29 → 0 | 33 | 33 → 1 | 1.6 % | õ 1 |
| Â | 29 | 16 → 0 | 34 | 12 → 1 | 1.6 % | Å 1 |
| Ë | 58 | 31 → 0 | 68 | 36 → 2 | 1.6 % | É 1, Ê 1 |
| Ï | 29 | 29 → 0 | 34 | 34 → 1 | 1.6 % | I 1 |
| Ù | 29 | 20 → 0 | 34 | 17 → 1 | 1.6 % | Ü 1 |
| í | 159 | 22 → 0 | 96 | 10 → 4 | 1.6 % | ï 1, î 1, f 1, i 1 |
| { | 66 | 3 → 0 | 73 | 3 → 2 | 1.4 % | ( 2 |
| œ | 37 | 30 → 0 | 38 | 30 → 1 | 1.3 % | e 1 |
| X | 128 | 0 → 0 | 101 | 0 → 3 | 1.3 % | x 2, m 1 |
| À | 129 | 44 → 1 | 119 | 34 → 2 | 1.2 % | A 2, Ì 1 |
| \> | 87 | 0 → 0 | 101 | 1 → 2 | 1.1 % | b 2 |
| I | 6,446 | 796 → 41 | 3,204 | 462 → 46 | 0.9 % | l 44, 1 31, left out 5, i 4 |
| ♪ | 1,453 | 1453 → 6 | 911 | 911 → 15 | 0.9 % | left out 7, n 4, l 2, D 2 |
| ù | 65 | 15 → 1 | 52 | 1 → 0 | 0.9 % | u 1 |
| l | 15,432 | 586 → 62 | 7,294 | 450 → 124 | 0.8 % | I 112, L 37, left out 16, Í 7 |
| • | 58 | 11 → 0 | 66 | 5 → 1 | 0.8 % | left out 1 |
| Ê | 58 | 46 → 0 | 67 | 48 → 1 | 0.8 % | left out 1 |
| \~ | 116 | 21 → 0 | 136 | 40 → 2 | 0.8 % | - 2 |
| Ý | 58 | 18 → 1 | 68 | 17 → 0 | 0.8 % | Y 1 |
| J | 562 | 7 → 5 | 333 | 7 → 2 | 0.8 % | left out 3, ( 2, U 1, j 1 |
| È | 66 | 28 → 0 | 72 | 16 → 1 | 0.7 % | Ê 1 |
| \[ | 1,825 | 254 → 6 | 861 | 123 → 11 | 0.6 % | left out 9, : 3, I 2, L 1 |
| û | 84 | 13 → 1 | 77 | 12 → 0 | 0.6 % | ů 1 |
| » | 84 | 7 → 0 | 82 | 9 → 1 | 0.6 % | \> 1 |
| 3 | 468 | 0 → 3 | 372 | 0 → 2 | 0.6 % | 5 5 |
| Ç | 94 | 3 → 0 | 87 | 2 → 1 | 0.6 % | ç 1 |
| ê | 115 | 5 → 1 | 73 | 2 → 0 | 0.5 % | ì 1 |
| O | 1,424 | 27 → 7 | 975 | 23 → 5 | 0.5 % | o 7, 0 3, left out 2 |
| ô | 116 | 22 → 1 | 98 | 11 → 0 | 0.5 % | Ô 1 |
| ' | 5,078 | 206 → 3 | 2,713 | 163 → 31 | 0.4 % | left out 28, \~ 2, J 1, € 1 |
| ¿ | 136 | 5 → 1 | 109 | 3 → 0 | 0.4 % | ¡ 1 |
| å | 345 | 61 → 1 | 189 | 24 → 1 | 0.4 % | â 1, ã 1 |
| f | 3,314 | 7 → 6 | 1,850 | 11 → 12 | 0.3 % | left out 11, F 4, \] 2, Í 1 |
| \] | 1,825 | 231 → 2 | 861 | 113 → 7 | 0.3 % | 1 3, left out 3, J 1, Ì 1 |
| 0 | 2,058 | 7 → 4 | 1,536 | 11 → 8 | 0.3 % | O 9, ) 1, \* 1, left out 1 |
| è | 180 | 1 → 0 | 125 | 2 → 1 | 0.3 % | e 1 |
| Z | 197 | 0 → 0 | 147 | 1 → 1 | 0.3 % | Ž 1 |
| - | 1,857 | 79 → 2 | 1,041 | 45 → 6 | 0.3 % | left out 6, 4 1, • 1 |
| ü | 224 | 2 → 1 | 144 | 0 → 0 | 0.3 % | u 1 |
| ( | 474 | 1 → 1 | 266 | 2 → 1 | 0.3 % | left out 2 |
| F | 696 | 5 → 3 | 416 | 5 → 0 | 0.3 % | E 2, left out 1 |
| q | 276 | 4 → 1 | 117 | 1 → 0 | 0.3 % | g 1 |
| ö | 335 | 0 → 1 | 216 | 0 → 0 | 0.2 % | ô 1 |
| U | 387 | 1 → 1 | 213 | 0 → 0 | 0.2 % | Ü 1 |
| W | 1,840 | 3 → 3 | 1,164 | 4 → 2 | 0.2 % | w 5 |
| 7 | 468 | 0 → 0 | 366 | 4 → 1 | 0.1 % | left out 1 |
| . | 13,062 | 307 → 5 | 7,322 | 253 → 19 | 0.1 % | left out 19, , 2, 0 1, E 1 |
| i | 14,665 | 41 → 2 | 6,824 | 40 → 22 | 0.1 % | left out 6, l 5, 1 5, m 2 |
| 1 | 2,199 | 6 → 3 | 1,441 | 3 → 1 | 0.1 % | I 4 |
| V | 579 | 1 → 1 | 359 | 0 → 0 | 0.1 % | left out 1 |
| , | 3,832 | 9 → 3 | 1,870 | 6 → 3 | 0.1 % | left out 3, . 3 |
| S | 1,836 | 19 → 1 | 1,098 | 16 → 2 | 0.1 % | s 3 |
| 5 | 1,055 | 2 → 0 | 936 | 10 → 2 | 0.1 % | left out 1, s 1 |
| 9 | 578 | 20 → 0 | 447 | 28 → 1 | 0.1 % | left out 1 |
| c | 4,211 | 39 → 4 | 2,264 | 34 → 2 | 0.1 % | C 5, : 1 |
| é | 733 | 5 → 0 | 423 | 3 → 1 | 0.1 % | left out 1 |
| L | 2,239 | 0 → 0 | 1,256 | 1 → 3 | 0.1 % | l 1, I 1, left out 1 |
| A | 2,325 | 1 → 1 | 1,420 | 1 → 2 | 0.1 % | Å 3 |
| C | 1,021 | 2 → 1 | 610 | 0 → 0 | 0.1 % | c 1 |
| v | 2,428 | 6 → 0 | 1,191 | 13 → 2 | 0.1 % | V 2 |
| s | 12,531 | 65 → 5 | 6,109 | 29 → 5 | 0.1 % | S 10 |
| p | 2,700 | 17 → 1 | 1,433 | 0 → 1 | 0.0 % | g 1, l 1 |
| g | 4,495 | 7 → 3 | 2,055 | 1 → 0 | 0.0 % | left out 3 |
| T | 1,555 | 0 → 1 | 739 | 0 → 0 | 0.0 % | l 1 |
| ? | 2,964 | 16 → 0 | 1,690 | 5 → 2 | 0.0 % | left out 1, P 1 |
| y | 3,610 | 0 → 1 | 1,462 | 1 → 1 | 0.0 % | ÿ 1, left out 1 |
| o | 15,289 | 35 → 7 | 7,710 | 11 → 2 | 0.0 % | O 6, 0 2, left out 1 |
| u | 6,013 | 24 → 2 | 2,740 | 15 → 1 | 0.0 % | U 1, ú 1, 1 1 |
| m | 5,808 | 3 → 1 | 3,049 | 10 → 2 | 0.0 % | 1 2, n 1 |
| ! | 2,185 | 43 → 1 | 1,136 | 30 → 0 | 0.0 % | I 1 |
| a | 15,744 | 5 → 4 | 7,882 | 2 → 2 | 0.0 % | å 2, d 1, left out 1, à 1 |
| t | 14,121 | 6 → 1 | 6,363 | 9 → 4 | 0.0 % | left out 2, E 1, £ 1, m 1 |
| e | 22,262 | 3 → 3 | 10,592 | 2 → 4 | 0.0 % | q 2, è 2, æ 1, ? 1 |
| w | 3,446 | 21 → 0 | 1,522 | 8 → 1 | 0.0 % | W 1 |
| h | 8,792 | 2 → 2 | 3,983 | 0 → 0 | 0.0 % | left out 2 |
| r | 11,529 | 8 → 0 | 6,168 | 11 → 2 | 0.0 % | T 1, left out 1 |
| n | 12,890 | 5 → 1 | 6,332 | 3 → 0 | 0.0 % | h 1 |

Always right in all lines: `# $ % & ) + 2 4 6 8 : ; < = @ B D E G H K M N P Q R Y _ b d j k x z ¡ £ § « ® ± ² Á Ã Æ É Ì Ñ Ô Ú Û ß à á â ã ä æ ç ë ñ ò ó ÷ ú ć Œ Š „ €`

In names, `ș ā ō` never come out (as before) and `ő` is right one time in three: neither reader knows them.

## 4. What it costs

Measured on a computer, with the finished app code on Android 11's own runtime, not on the Fire TV:

- **Time:** 5–6 ms a picture for the letters (95 in 100 under 15, slowest 96), beside 120–130 ms for the recognition
  itself. Setting up the reader for a film: 0.2 s. All of it on the thread that reads pictures anyway, ahead of time.
- **Memory:** a picture waiting to be read takes 6–30 KB; it took 50–90 KB before. The reader's own file is 120 KB.
- **The app itself:** 3,145 tests pass. A made-up film with 25 such subtitles, played in the app on a simulated TV: 12
  of 12 different subtitles seen on screen were right.

## 5. Tried and left out

- **One brightness limit for all:** taking half-bright dots as part of the letters helps thin DVD letters (86 → 93 % of
  lines) but makes others touch (98.3 → 96.3 %). Hence the second look, and only where letters aren't plain to see.
- **Judging the second look by how much both agree:** it then sides with the recognition's own mistakes.
- **Trusting the recognition's `"` or its last full stop more:** it says a double mark 82 times where there is a single
  one, and a full stop 37 times where there is none; more would be lost than gained.

## 6. Not known yet

- How long it takes on the Fire TV Stick, and what it makes of real discs: both only tried here.
