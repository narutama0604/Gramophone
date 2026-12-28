# Gramophone 魔改造メモ

FoedusProgramme/Gramophone (beta) の fork。完全オフライン・Android標準準拠の看板を
どこまで破るか実験する場所。

- ビルド: GitHub Actions の `Build (mod)` ワークフロー (debug APK を artifact に出力)
- upstream の android.yml / sync_to_weblate.yml は未使用だが有効なままで、pushのたびに走って失敗する (無効化は本人のGitHub画面操作待ち。Actions再無効化の遠因になりうる)
- 2026-12-25: fork + build-mod.yml 投入
- 2026-12-25: LrcFetcher統合。歌詞が無い曲は再生中にオンライン取得 (8ソース、単語単位優先) して即表示し、同名 .lrc 保存を試行 (書けなければアプリ内キャッシュ)。歌詞設定にトグルあり (既定ON)。INTERNET権限を追加
- 2026-12-25: メタデータ書き込み (第2弾)。曲メニュー/詳細画面から「タグ編集」: 曲名・アーティスト・アルバム・年・ジャンル・トラック/ディスク番号・作曲者の編集、ジャケット差し替え/削除、歌詞のタグ埋め込み (同名ファイル→キャッシュ→オンライン取得)、iTunes/Deezer/MusicBrainz のオンライン検索で候補反映。書き込みエンジンは Kyant0/taglib 1.0.6、一時コピー経由+MediaStore書き込み許可フローで元ファイル保護
- 2026-12-25: debugビルドをrelease化 (R8最適化+リソース縮小+isDebuggable=false、LeakCanary削除)。パッケージ名の .debug とサンタ帽アイコンは維持し上書き更新可能。LeakCanaryが11kBのAndroidX Transitionリークで55〜113MBのヒープダンプを吐いていたため
- 2026-12-25: アルバム単位の一括整備 (第3弾)。アルバム長押しメニューとホームメニュー「ライブラリ整備」ハブ (不足バッジ付きアルバム一覧) から、歌詞一括取得 (不足分だけ順次取得、進捗・キャンセル、任意でタグ埋め込み) とメタデータ一括補完 (オンライン候補→プレビュー→全曲へジャケット/アルバム名/アルバムアーティスト/年/ジャンル適用、書き込み許可は全曲分1回) ができる
- 2026-12-26: メタデータ検索をアルバム対応に改良。アルバム一括補完は iTunes entity=album / Deezer /search/album / MusicBrainz release 検索を使い、ディスク表記 (Disc 2 等) を落として検索、候補が少なければ代表曲の曲名から逆引き。一括補完と曲単位タグ編集の両方に書き換え可能な検索ボックスを追加
- 2026-12-26: 再生画面リデザイン (第4弾)。上段アイコン (タイマー・再生速度) を下段へ移動し閉じるボタンは廃止 (スワイプ/戻るで閉じる)、お気に入りを曲名の右へ、シャッフル/リピートを再生コントロール列の両端へ、下段は歌詞/タイマー/再生速度/キュー。ジャケット背後にぼかした同画像の後光 (API 31+ RenderEffect、それ未満は半透明拡大のみ) と影、一時停止でジャケット+後光が0.92倍に縮むアニメーション、シークバー太め+丸つまみ、曲名を太く大きく
- 2026-12-26: 再生画面の背景をApple Music風に変更。ジャケット後光と一時停止時の縮小アニメーションは廃止し、ジャケットを全面に拡大して強くぼかし (API 31+ RenderEffect 100px) + 暗転 + 下ほど暗いグラデーションを敷く背景に差し替え、曲切替時はクロスフェード。API 30以下は動的カラー背景+グラデーションのみ
- 2026-12-26: 再生画面リデザイン第2弾 (Expressive)。再生コントロール5ボタンの中心をガイドライン (10/30/50/70/90%) で等間隔化し、前曲/次曲は接続形状 (外側大・内側小の角丸) + シャッフル/リピートはトーナル円 + 押下スケールアニメでボタン群に近似 (ToggleGroupは非チェック動作・クッキー型再生ボタン・等間隔と両立しないため不採用)。ハートは26dpで曲名と同行 center_vertical 揃え (固定オフセット廃止、タッチ52dp維持)、曲名は700・字間-0.01。背景のぼかしジャケット+暗転グラデーションを廃止し、ジャケット代表色の動的カラーから生成するトーングラデーション (上明→下暗、共通util TonalGradient、歌詞画面も同背景) に差し替え曲切替でアニメーション。下段4アイコンは浮遊ピル容器 (Floating Toolbar風) に収容。横画面レイアウトも追従
- 2026-12-26: Expressive対応バッチ2 (独立改善)。検索画面をMaterial SearchBar (ピル型容器に入力行を重ねる方式。EditText内包はSearchBarが子ViewをcenterViewとしてalpha=0にするため不可、SearchViewは結果リスト常時表示と競合するため不使用) に置換、スリープタイマーはMaterialButtonToggleGroupチップ3行+曲終わり待機チップで選択→OK確定に変更 (分数/この曲の終わり/その他カスタム/EOSは全て維持)、カード角丸をリスト6→12dp・グリッド10→16dpに拡張しミニプレーヤーは20dp角丸カードで左右12dp・下8dp浮かせる浮遊化 (シート自体は透明化、フルプレーヤーは自前背景のため影響なし)、一括整備3画面の進捗をSquigglyProgress流用の波打ちバー化 (検索中は不定形) しメタデータ候補カードは選択時に角丸16→28dp+secondaryContainer+枠線に変化
- 2026-12-27: Actions再有効化に伴いビルド再トリガー (バッチ2修正の確認)
- 2026-12-27: resourcePlaceholders失敗の再現確認のため再トリガー
- 2026-12-27: Expressive対応バッチ3 (アルバム詳細ヘッダーの再生+シャッフル接続ピル+ジャケット色トーン背景、タブ選択と歌詞スクロールのバネモーション、設定カテゴリのグループ化、キュー操作列のピル容器化)。あわせて resourcePlaceholders プラグインを除去 (resourcePlaceholdersForDebug がAGP9.2.1+aboutlibraries生成resで失敗するため。shortcuts.xml は main/debug ソースセットに applicationId を直接記載)
- 2026-12-27: 修正4件。アルバム詳細はトーングラデーションを画面全体 (ヘッダー〜曲リスト) に適用、ミニ→フル展開時は背景が半透明でリストが透けないよう不透明化を早めた、スリープタイマーをボトムシート化 (大きい数字タップで数値入力+スライダー+15/30/60分/曲の終わりチップ+開始ボタン+曲終わり待機スイッチ)、オーディオ信号チェーンを項目グループ化したラベル/値表示に整理

- 2026-12-27: 歌詞画面刷新 (仕様書準拠)。ヘッダー (ジャケットサムネイル+曲名/アーティスト+ハート)、現在行28sp太字+単語単位ハイライト、前後行ぼかし1.5dp/遠行3dp (API31+ RenderNode、未満は透明度のみ)、下部シークバー+再生列+下部バー常時表示、ジャケットが左上へ縮む共有要素アニメーション近似。スリープタイマーはプリセット即開始+キーボード隠れ修正
- 2026-12-27: APK署名固定。固定keystoreをbase64テキスト (app/mod-signing.keystore.b64) で置きGradleタスクでデコードしてdebugビルドタイプに署名し、上書きインストール可能に。公開リポジトリのため第三者も同じキーで署名できる既知のトレードオフ (個人用の上書き更新専用)
- 2026-12-27: ホーム作り直し。下部ドック (ミニプレーヤー+ホーム/検索/ライブラリ3タブを角丸36dpカプセルに統合、選択タブが伸びて名前表示)、ホームは棚構成 (最近聞いた/今日のおすすめ/よく聞く/最近追加/ジャンル/アーティスト、空棚は非表示)、右上に設定単体ボタン、検索はドックタブへ移設。再生履歴・回数は PlayStats で記録開始 (最初は空で使うほど育つ)
- 2026-12-28: ドックタブをモック準拠に作り直し。切替は550ms cubic-bezier(.22,1.18,.36,1) の軽いオーバーシュートで、タブ幅・ラベル幅/余白/透明度・ピル・色が1つのfloat位置で同期。タブ行を左右ドラッグするとピルと上のページ (ホーム/検索/ライブラリ) が指に追従し、離すと最寄りタブへ吸い付く (DockTabRow + MainTabsFragment.setPagePosition)。ページ自体のスワイプは未対応 (棚の横スクロール/ライブラリ内タブと競合するため)

## コードの歩き方 (魔改造部分)

upstream由来コードは原則そのまま。魔改造は主に以下の追加ファイルと、既存ファイルへの最小限の差し込みでできている。

### オンライン歌詞 (logic/utils/online/)
- `LyricsOnline.kt`: 8ソース (lrc.red / lrc.red v1 / LyricsPlus / Unison / BetterLyrics / LRCLIB / KuGou / QQ) への取得。外部依存ゼロ (HttpURLConnection + org.json)
- `OnlineLyrics.kt`: 取得結果の保存 (同名 .lrc 試行→アプリ内キャッシュ) と、見つからない曲の7日間再試行抑制
- `LrcParser.kt` / `TtmlParser.kt` / `WordLyricsCodec.kt` / `LrcWriter.kt`: 歌詞形式の読み書きと単語単位タイミングの変換
- 差し込み先: `GramophonePlaybackService` の歌詞経路3段目 (同名ファイル→埋め込みタグ→オンライン)。設定 `online_lyrics` (既定ON)

### メタデータ書き込み (logic/utils/tag/)
- `TagEditor.kt`: 一時コピーへ書き換え→再読込検証→元URIへ上書き。失敗時元ファイル無傷。エンジンは Kyant0/taglib
- `MetadataSearch.kt`: iTunes / Deezer / MusicBrainz の曲・アルバム検索 (ディスク表記正規化、代表曲からの逆引き込み)
- `AlbumBatch.kt`: アルバム一括整備の共通処理 (書き込み許可を全曲分まとめて取得)
- 画面: `TagEditFragment` (曲単位)、`AlbumLyricsBatchFragment` / `AlbumMetadataBatchFragment` (アルバム単位)、`LibraryToolsFragment` (整備ハブ)。入口は曲メニューとアルバム長押し

### 再生画面・歌詞画面 (ui/components/)
- `FullBottomSheet.kt`: フルプレーヤー本体 (upstream由来に魔改造が最も濃く入っているファイル。配置・トーン背景・歌詞開閉アニメーション・スリープタイマーシート)
- `NewLyricsView.kt`: 歌詞画面 (ぼかし段階・単語ハイライト・行切替)。旧 `LyricsView.kt` は lyric_ui_v2 OFF時のレガシー表示
- `TonalGradient.kt` (logic/utils/): ジャケット代表色からのトーングラデーション生成。再生画面・歌詞画面・アルバム詳細で共用
- `WavyProgressView.kt`: 一括整備の波打ち進捗バー

### ホーム・ドック (ui/fragments/)
- `MainTabsFragment.kt`: ホーム/検索/ライブラリ3ページの器。float位置でページを横並びスライドさせる
- `PreviewBottomSheet.kt` + `DockTabRow.kt` (ui/components/): 下部ドック本体とタブ行のドラッグ判定。位置の駆動源はPreviewBottomSheet
- `HomeFragment.kt`: 棚構成のホーム (最近聞いた/今日のおすすめ/よく聞く/カテゴリ棚)
- `PlayStats.kt` (logic/utils/): 再生履歴・回数の記録 (専用SharedPreferences)。サービス側の曲遷移で記録

### ビルドまわり
- debugビルドタイプをrelease化している (R8+リソース縮小+isDebuggable=false)。名前は assembleDebug のままだが中身はrelease相当。パッケージ名 .debug とサンタ帽アイコンは素のGramophoneと並行インストールするための目印
- 署名は固定keystore (上記2026-12-27参照)。ワークフロー (.github/workflows/build-mod.yml) はClaude側からpushできないため、変更は本人のWebコミットが正規ルート
- ビルド失敗時のログはActions APIで直接読める (診断コミットを積まない)
