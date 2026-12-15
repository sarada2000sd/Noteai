# NoteQuest

An English-first, local-first Android study companion.

## Current foundation
- Kotlin + Jetpack Compose UI shell
- Android Keystore AES-GCM encrypted local Gemini API key storage
- Gemini API model discovery using `models.list` and `generateContent` capability filtering
- Auto / Last successful / Manual model strategy UI
- GitHub Actions debug APK workflow
- White launcher background with a small centered black pencil mark

## Build
Push to `main` or run **Actions → Android APK → Run workflow**. Download the `NoteQuest-debug-apk` artifact from the successful run.

## Important
This repository currently contains the app foundation and settings/model discovery screen. Notebook image processing, Room-backed notes and question bank, adaptive quiz selection, backup/restore and analytics still need implementation and device testing before this is a feature-complete release.
