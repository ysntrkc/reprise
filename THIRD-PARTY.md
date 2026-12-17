# Third-party material

Reprise's own source code is licensed under the [GNU Affero General Public License v3.0 or
later](LICENSE). The material below
is not Reprise's and keeps its own terms.

## Exercise catalogue

Reprise does not commit the exercise catalogue. The server imports it at runtime from two public
feeds into its own database, and each client shows where every catalogue exercise came from on the
exercise's detail screen.

### free-exercise-db

- Source: [yuhonas/free-exercise-db](https://github.com/yuhonas/free-exercise-db), read from
  `dist/exercises.json`.
- Dataset: released by its maintainer under [The Unlicense](https://unlicense.org/) (public
  domain dedication).
- Pictures: the server mirrors the dataset's exercise pictures into its own media volume and serves
  them at `/media/exercises/` (a plain static path, reachable without signing in); they are not in
  this repository. **The free-exercise-db maintainer states
  that the origin and royalty status of these pictures are unknown**
  ([yuhonas/free-exercise-db#2](https://github.com/yuhonas/free-exercise-db/issues/2)). Anyone
  hosting Reprise decides for themselves whether to enable the picture mirror
  (`app.catalog.images.enabled`).
- Test fixtures: `api/src/test/resources/catalog/free-exercise-db-sample.json` is a small excerpt of
  the dataset.

### wger

- Source: the [wger](https://wger.de) exercise API (`/api/v2/exerciseinfo/`), fetched at runtime.
- Licence: per entry, as wger publishes it: [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/),
  [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) or
  [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/). Entries with any other licence, or
  whose English translation is licensed differently from the exercise, are not imported. Each imported
  exercise keeps its licence code, author and source link, and the clients show them with the note
  that formatting was converted to plain text. No wger images are imported.
- `api/src/main/resources/catalog/wger-selection.json`: Reprise's curated selection of wger
  entries; see [its licence note](api/src/main/resources/catalog/wger-selection.LICENSE.md).
- Test fixtures `api/src/test/resources/catalog/wger/page-1.json` and `page-2.json` are excerpts of
  wger API responses containing these entries, each under
  [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) as wger lists them (modified:
  responses trimmed to the fields the importer reads):
  - "2 Handed Kettlebell Swing" (wger exercise 9) by deusinvictus
  - "Yoga exercise: Cow-cat" (wger exercise 1244) by damnlost
  - "Couch Stretch" (wger exercise 2525) by Croak6728

## Fonts

| Font | Where | Licence |
|---|---|---|
| Saira, Saira Condensed | `web/src/assets/fonts/`, `docs/design-system/fonts/` | [SIL Open Font License 1.1](web/public/licenses/Saira-OFL.txt) ([Saira Condensed](web/public/licenses/Saira-Condensed-OFL.txt)) |
| Roboto Flex | Android app | [SIL Open Font License 1.1](mobile/android/app/src/main/assets/licenses/roboto_flex_OFL.txt) |
| DejaVu Sans | PDF export (`api/src/main/resources/fonts/`) | [DejaVu Fonts License](api/src/main/resources/fonts/DejaVu-LICENSE.txt) |

## Libraries

Dependencies are declared in `pom.xml` / `api/pom.xml`, `web/package.json`, `mcp/package.json` and
`mobile/android/gradle/libs.versions.toml`, each under its own licence. Two worth naming:

- [OpenHTMLtoPDF](https://github.com/openhtmltopdf/openhtmltopdf) (PDF export) is licensed under
  the LGPL 2.1 or later; the API image ships it unmodified as a separate library jar.
- Material Symbols / Material Icons (Android) are licensed under the
  [Apache License 2.0](https://github.com/google/material-design-icons/blob/master/LICENSE).
