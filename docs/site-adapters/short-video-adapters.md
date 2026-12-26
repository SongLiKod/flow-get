# 短视频平台适配清单与回归用例

版本：2026.12.26（与 `app/src/main/assets/adapters/short_video_adapters.json` 同步）

| 平台 | 适配器 ID | 版本 | 匹配域名 | 解析策略 | 失效回退 |
|---|---|---|---|---|---|
| 抖音 | douyin | 1.2 | douyin.com / iesdouyin.com | 分享文案提取 URL → 短链跟随 → 页面 og/JSON 内嵌 play_addr/url_list 提取 | 浏览器嗅探 / 录制兜底 |
| 快手 | kuaishou | 1.1 | kuaishou.com / chenzhongtech.com / gifshow.com | 同上通用提取（video_url/playUrl/url_list） | 浏览器嗅探 / 录制兜底 |
| 微信视频号 | wechat_channels | 1.2 | weixin.qq.com / channels.weixin.qq.com / finder.video.qq.com | 优先调用「API 管理」中的 `视频号第三方解析 API`（默认 `sph.litao.workers.dev`，可替换为任意可用第三方解析服务，兼容 `feedInfo.h264VideoInfo/h265VideoInfo`、`video_url`/`play_url`/`qualities` 等返回）；再用 `视频号公开预览接口` 补全文案/作者/封面；仍无直链时用 `视频号元宝解析接口` + `视频号凭证 Feed 接口` 配合内置浏览器元宝登录态兜底 | 浏览器嗅探 / 录制兜底 |
| 小红书 | xiaohongshu | 1.0 | xiaohongshu.com / xhslink.com | 短链跟随 + 通用媒体地址提取 | 浏览器嗅探 / 录制兜底 |
| 哔哩哔哩 | bilibili | 1.0 | bilibili.com / b23.tv | 短链跟随 + 页面视频地址提取 | 浏览器嗅探 / 录制兜底 |
| 豆包 | doubao | 1.3 | doubao.com | 分享页为 SPA 壳页面；所有接口均来自「API 管理」内置条目：`豆包视频分享信息`、`豆包无水印视频模型`、`豆包无水印媒体信息`、`豆包无水印资源兜底`，可在界面改地址/请求头/请求体；无水印链路走 `get_video_model` → `fallback_api` → AES-CBC 解密，失败回退媒体信息/无水印资源接口，未登录保留水印版并提示登录 | 浏览器嗅探 / 录制兜底 |
| 通用 | general | 1.0 | 任意 | og:video / video 标签 / 正则媒体地址 | 录制兜底 |

回归用例（手动）：
1. 复制公开分享文案（含短链 + 中文标题）→ 解析 → 返回标题、封面、至少一个可播放直链。
2. 短链重定向 3xx → 跟随到最终页面并解析成功。
3. 页面 DRM/登录墙 → 返回明确原因，提供浏览器嗅探/录制兜底入口。
4. 声明式仅解析公开可访问内容，不绕过登录、风控与加密；不提供去版权标识能力。
5. 适配失败时，其他平台解析不受影响；适配清单可版本化更新。
