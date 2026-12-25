# Gramophone 魔改造メモ

FoedusProgramme/Gramophone (beta) の fork。完全オフライン・Android標準準拠の看板を
どこまで破るか実験する場所。

- ビルド: GitHub Actions の `Build (mod)` ワークフロー (debug APK を artifact に出力)
- upstream の android.yml / sync_to_weblate.yml は fork では使わない
- 候補: オンライン歌詞取得 (LrcFetcher統合) / デザイン / クロスフェード+スリープタイマー
- 2026-12-25: fork + build-mod.yml 投入。初回ビルド確認中
- 2026-12-25: LrcFetcher統合。歌詞が無い曲は再生中にオンライン取得 (8ソース、単語単位優先) して即表示し、同名 .lrc 保存を試行 (書けなければアプリ内キャッシュ)。歌詞設定にトグルあり (既定ON)。INTERNET権限を追加
- 2026-12-25: メタデータ書き込み (第2弾)。曲メニュー/詳細画面から「タグ編集」: 曲名・アーティスト・アルバム・年・ジャンル・トラック/ディスク番号・作曲者の編集、ジャケット差し替え/削除、歌詞のタグ埋め込み (同名ファイル→キャッシュ→オンライン取得)、iTunes/Deezer/MusicBrainz のオンライン検索で候補反映。書き込みエンジンは Kyant0/taglib 1.0.6、一時コピー経由+MediaStore書き込み許可フローで元ファイル保護
- 2026-12-25: debugビルドをrelease化 (R8最適化+リソース縮小+isDebuggable=false、LeakCanary削除)。パッケージ名の .debug とサンタ帽アイコンは維持し上書き更新可能。LeakCanaryが11kBのAndroidX Transitionリークで55〜113MBのヒープダンプを吐いていたため
