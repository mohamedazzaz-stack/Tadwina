# Tadwina 1.8.0 – UI redesign

This revision rebuilds the main navigation surfaces around the supplied Tadwina reference screens:

- Home: branded teal botanical header, note count, folder rows, Today note-card grid, floating New note action, and bottom navigation.
- Collections: branded header, Library rows, folder rows with counts, and tags section.
- Search: branded header, rounded search field, empty/search results area, and floating New note action.
- Settings: branded header and theme-aware settings surfaces.
- Theme list: alphabetized light and dark groups.
- Languages: added Spanish, French, and Portuguese app locales; expanded Arabic strings and locale picker.
- Tables: editor dialog cells now render as bordered cells with spacing and styled row/column controls while preserving Markdown storage.

Existing note storage formats and data model were not changed.

Build note: APK compilation could not be completed in this environment because the Gradle 8.10.2 distribution is not cached and network access to services.gradle.org is unavailable. Build with `./gradlew assembleDebug` in an Android/Gradle environment.
