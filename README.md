# 飞雪影视 FeixueTV

面向 Android TV 和电视盒子的影视客户端，支持遥控器浏览、手机扫码输入、多源聚合搜索和内置源站会员播放授权。

[下载最新版 APK](https://github.com/luoyechenfei/feixue-film/releases/latest) · [在线更新清单](releases/latest.json)

## 功能

- 首页提供推荐、分类和筛选，支持搜索、收藏和播放历史。界面采用双栏导航、渐变背景和遥控器焦点动画。
- 同一局域网内，手机可扫码输入搜索词，也可填写源站账号、密码和电视上显示的验证码，由电视确认登录。
- 会员中心使用苹果 CMS 前台账号，提供每日签到、会员资料、修改昵称和密码。注册及登录记录依赖源站会员页面提供对应字段。
- 详情页可在登录前查看线路和集数。内置源点播时由源站逐集检查权限。其他片源可用于浏览和搜索，播放需要对应的源站鉴权接入。
- 播放器支持 ExoPlayer、IJK 和外部播放器。ExoPlayer 提供 192 MiB 的有界磁盘缓存，播放列表和密钥仍从源站请求。当前版本从详情页选择需要授权的剧集，连续切集尚未接入逐集授权。

## 使用

- 方向键移动焦点，OK 确认。播放页按 OK 或方向键下呼出控制栏。
- 内置源使用现有 HTTP 站点。扫码输入使用局域网 HTTP。请使用可信网络。
- 设置 → 系统 → 检查更新。应用优先读取仓库的 `releases/latest.json`，也支持从 GitHub Releases 获取版本。

自定义片源可通过 JSON 或 `名称,地址` 导入。格式示例：

```json
[{"name":"示例源","url":"http://example.com/api.php/provide/vod/at/json"}]
```

## 苹果 CMS 电视授权接口

在网站根目录新增 [application/api/controller/Tvplay.php](server/maccms/application/api/controller/Tvplay.php)。电视端使用 `/api.php/tvplay/catalog` 读取线路和集数，使用 `/api.php/tvplay/authorize` 核验单集播放权限。接口复用源站的会员会话和播放权限规则。

`Tvplay.php` 单独部署即可，保留原有 `Vod.php`、`Provide.php` 和公共 API 设置。部署后可先验证游客能查看集数，且授权响应不含播放地址，再用具备相应权限的会员试播。

## 构建与发布

Android SDK 35、JDK 17，最低 Android 5.0（API 21）。

```bash
./gradlew testDebugUnitTest assembleDebug
```

发布时同步更新 Gradle 版本、`releases/latest.json`、仓库 APK 和 GitHub Release。升级包需使用与旧版一致的签名证书。

## 声明

本项目仅供学习交流。应用从配置的片源读取内容。
