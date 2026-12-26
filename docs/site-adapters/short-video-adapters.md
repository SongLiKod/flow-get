# 短视频平台适配清单与回归用例

版本：2026.12.26（与 `app/src/main/assets/adapters/short_video_adapters.json` 同步）

| 平台 | 适配器 ID | 版本 | 匹配域名 | 解析策略 | 失效回退 |
|---|---|---|---|---|---|
| 抖音 | douyin | 1.2 | douyin.com / iesdouyin.com | 分享文案提取 URL → 短链跟随 → 页面 og/JSON 内嵌 play_addr/url_list 提取 | 浏览器嗅探 / 录制兜底 |
| 快手 | kuaishou | 1.1 | kuaishou.com / chenzhongtech.com / gifshow.com | 同上通用提取（video_url/playUrl/url_list） | 浏览器嗅探 / 录制兜底 |
| 微信视频号 | wechat_channels | 1.1 | weixin.qq.com / channels.weixin.qq.com / finder.video.qq.com | 从 `/sph/<短码>` 提取短码 → 公开预览接口获取文案/作者/封面；视频直链需用户自行在内置浏览器登录元宝网页端，继承 Cookie 后用元宝解析接口换临时凭据再取 H.264/H.265 直链 | 浏览器嗅探 / 录制兜底；未登录时展示元数据并提示登录元宝 |
| 小红书 | xiaohongshu | 1.0 | xiaohongshu.com / xhslink.com | 短链跟随 + 通用媒体地址提取 | 浏览器嗅探 / 录制兜底 |
| 哔哩哔哩 | bilibili | 1.0 | bilibili.com / b23.tv | 短链跟随 + 页面视频地址提取 | 浏览器嗅探 / 录制兜底 |
| 豆包 | doubao | 1.0 | doubao.com | 分享页为 SPA 壳页面，从 `share_id` + `video_id(vid)` 调用 `/creativity/share/get_video_share_info` 获取主/备视频直链与封面 | 浏览器嗅探 / 录制兜底 |
| 通用 | general | 1.0 | 任意 | og:video / video 标签 / 正则媒体地址 | 录制兜底 |

回归用例（手动）：
1. 复制公开分享文案（含短链 + 中文标题）→ 解析 → 返回标题、封面、至少一个可播放直链。
2. 短链重定向 3xx → 跟随到最终页面并解析成功。
3. 页面 DRM/登录墙 → 返回明确原因，提供浏览器嗅探/录制兜底入口。
4. 声明式仅解析公开可访问内容，不绕过登录、风控与加密；不提供去版权标识能力。
5. 适配失败时，其他平台解析不受影响；适配清单可版本化更新。
