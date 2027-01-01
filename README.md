# 项目记工

工地记工 app：本地离线记工，没有账号、没有服务器，数据只存在自己手机里。
安卓（APK）和苹果（IPA）双版本，功能一致。

> 全新安装为初始状态：不含任何人的备份存档、项目记录或工人数据，只有 app 预置的默认项目「未命名」（可改名）；覆盖更新时自己手机里的数据保留。仓库与 Release 不包含任何备份文件。

## 功能

- **日历记工**：农历日历、点日期记工、本月工钱卡、金额可隐藏；日期标记：金额、红「休」、加班时长、借支绿点
- **记工**：点工 / 包工 / 工量，快捷按钮组（1个工、选工天、选小时、上下午、休息），加班自动折算工钱
- **借支 / 结算**：分类、备注、照片留证、日期多选
- **统计**：按时间/类型/项目/工人筛选，未结算金额，详细流水
- **班组长模式**：班组总览（全班总工钱/未结算/工人卡片/今日状态）、工人管理、批量记工、工人日历页、批量生成员工 PDF（一人一份）
- **PDF 工资表**：点「导出 PDF」进选月份页（快捷本月/近3月/近6月/全年，可多选跨年），右上角切换显示/隐藏工资、默认隐藏（隐藏版不含任何金额），可合并一份或每月一份，每月整月一页，备注不显示借支，无加班划横杠
- **主题与外观**：8 种主题颜色；浅色/深色/跟随系统；页面切换滑动；深蓝夜空启动动画（1.5 秒，我的页可关）
- **数据安全**：自动备份「记工自动备份.json」，可一键恢复；也可手动导出/导入备份
  - 安卓可自选备份位置（任意位置）：「我的」→「备份位置」→「选择任意文件夹」，在 app 内置浏览器里进入或新建任意文件夹（下载、Documents、微信目录等），点「备份到此文件夹」（第一次需打开一次「所有文件访问」权限），之后自动备份直接更新选定位置的文件；默认存下载文件夹
  - iPhone 自动备份固定存本机 Documents，不提供自定义备份位置
- **自动更新**：打开 app 自动检查 GitHub 新版本，有新版弹窗；安卓点立即更新后底部抽屉显示下载进度（百分比/大小/速度/三段状态），可取消、可后台下载，完成后提醒安装，数据保留

## 安装

### 安卓

到 [Releases](https://github.com/huaxi6/project-jigong/releases) 下载最新 `project-jigong-vX.Y.Z.apk` 安装。
以后有新版 app 内会弹窗，点立即更新即可覆盖升级，记工数据不丢。

### 苹果 iPhone

到 [Releases](https://github.com/huaxi6/project-jigong/releases) 下载最新 `project-jigong-vX.Y.Z.ipa`，
用**全能签**（或 AltStore 等签名工具）用自己的证书签名后安装。
有新版时 app 内弹窗，点立即更新下载新 IPA，再用全能签签名覆盖安装（不要先卸载，数据保留）。

> IPA 是未签名包，必须签名才能装。用买的开发者证书签名一般一年有效；
> 证书被吊销（掉签）时 app 打不开，换证书重新签名覆盖安装即可，数据不丢。

## 源码结构

- `www/`：app 页面（原生 HTML/CSS/JS，安卓/iOS 共用）
- `android/`：安卓 WebView 壳（Java）
- `ios/`：iOS WKWebView 壳（Swift），GitHub Actions 在 macOS 上编译未签名 IPA
- `tests/`：逻辑测试与 UI 检查（`node tests/logic.test.js && node tests/ui-check.js`）
- `build-apk.sh`：安卓打包脚本（签名密钥与口令只存本机，不入库）

## 发布新版

1. 同步改版本号：`android/AndroidManifest.xml`、`ios/ProjectJigong/Info.plist`、`ios/ProjectJigong.xcodeproj`、`www/app.js` 的 `APP_VERSION`
2. 在 `www/app.js` 与 `MainActivity` 的 `CHANGELOG_HISTORY` 顶部追加日志
3. 跑全部测试全过，`./build-apk.sh` 打 APK
4. 打 tag `vX.Y.Z` 推送，Actions 自动编译 IPA 并附到 Release；把 APK 也附到同一 Release 并写中文更新日志
5. 用户打开 app 即自动弹窗更新
