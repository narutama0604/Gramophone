# Gramophone 魔改造メモ

FoedusProgramme/Gramophone (beta) の fork。完全オフライン・Android標準準拠の看板を
どこまで破るか実験する場所。

- ビルド: GitHub Actions の `Build (mod)` ワークフロー (debug APK を artifact に出力)
- upstream の android.yml / sync_to_weblate.yml は fork では使わない
- 候補: オンライン歌詞取得 (LrcFetcher統合) / デザイン / クロスフェード+スリープタイマー
- 2026-12-25: fork + build-mod.yml 投入。初回ビルド確認中
