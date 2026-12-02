---
title: 在 Compose 里复刻 Telegram 的返回和切换
link: telegram-back
description: 从 Telegram 13.4.0 源码提取系统返回手势、任意位置横滑与 tab 切换的参数和曲线，附 Jetpack Compose 实现、排坑清单与 adb 验证脚本。
ogImage: https://image.hyoban.cc/posts/telegram-back/cover.jpg
ogDescription: 参数、算法和可落地的 Compose 代码。
pubDate: '2026-12-01T13:00:00.000Z'
---

> 本文由 AI 撰写，内容整理自 [Here](/here/) 的实现。如需给 coding agent 阅读，可直接读取本文的 [纯 Markdown 版](/telegram-back.md)。

本文说明如何在 Jetpack Compose + Navigation 3 中复刻 Telegram Android 的三种交互。参数取自 Telegram 13.4.0 的源码，代码按模块节选，复制后补齐 import 并按项目改名即可接入。还在用 Navigation Compose（Nav2）的，接入方式见[附录](#附录navigation-compose-接入)。

## 先看结论

- **系统返回手势**：页面先缩成一张卡片，最多挪 56dp；松手后才整页滑走，固定 380ms（取消为 320ms）。
- **在页面任意位置横滑**：页面一比一跟着手指；拖过屏宽的三分之一，或者甩得够快，就返回。
- **点击底部 tab**：新旧两页并排，整屏滑过去，320ms。
- **比 Telegram 多做的**：非首页 tab 上的系统返回手势也跟手，首页从左边跟着拖进来，松手滑完；首页 tab 上留给系统画回到桌面的预览。
- **关键做法**：页面按手势状态自己画，Navigation 只负责同时保留两个页面；离开的动画播完，再让 Navigation pop。

最少要做的事：

1. 看[三段动画](#三段动画)的参数，知道要做成什么样。
2. 复制[返回控制器 BackGesture](#返回控制器-backgesture) 接管 Navigation 的返回，并给 `NavDisplay` 的返回处理一个独立的 dispatcher。
3. 每个页面套上[页面绘制 backPreview](#页面绘制-backpreview)，被推入的页面再加上[页面横滑 swipeBack](#页面横滑-swipeback)。
4. 在 `MainActivity` 里加上[一行窗口设置](#接入-navdisplay)，否则部分系统不发返回进度。
5. 如需 tab 滑动，按[点击切换 TabSlide](#点击切换-tabslide) 把 tab 页放在 `NavDisplay` 下层的常驻布局里，最后对照[检查清单](#检查清单)逐条确认。

## 为什么不用默认的过渡

`NavDisplay` 自带的过渡和 Navigation Compose 的 `DefaultNavTransitions` 一样：进入和退出都淡入淡出 700ms，pop 用同样的过渡；预测式返回时，回来的页面淡入，离开的页面以中心为原点缩到 0.7，进度由系统手势直接 seek。和 Telegram 比，差在这几处：

- **只能从屏幕边缘起手。** 预测式返回只响应系统手势，没有「在页面任意位置横滑」。
- **形状不对。** 缩放中心固定在页面中心，不跟手指的高度；没有 56dp 的位移上限，也没有随位移变化的遮罩。
- **松手后的节奏不对。** 完成时播的是 pop 过渡本身，取消时按剩余进度 × 过渡总时长回到原处，都不能按距离算时长、换成 ease-out quint。

这些都要按手势状态逐帧算，所以页面自己画，Navigation 只负责同时保留两个页面。

## 适用范围

- **依赖**：`androidx.activity:activity-compose:1.13+`、`androidx.navigation3:navigation3-runtime` 和 `navigation3-ui:1.2+`、`androidx.navigationevent:navigationevent-compose:1.1+`（由 activity / navigation3 传递引入，也可显式声明）、`androidx.compose:compose-bom:2026.09+`。页面要有各自的 ViewModel 时，再加 `androidx.lifecycle:lifecycle-viewmodel-navigation3`。文中用的 `LocalNavigationEventDispatcherOwner` 和 `DirectNavigationEventInput` 属于新的 `androidx.navigationevent` 架构，不适用于旧版 `OnBackPressedDispatcher`。
- **系统**：预测式返回需要 Android 14+，并在 `AndroidManifest.xml` 的 `<application>` 上开启 `android:enableOnBackInvokedCallback="true"`；读屏幕圆角需要 Android 12+（API 31+，`minSdk < 31` 时按版本判断回退默认圆角）。
- **Telegram 源码**：`ActionBarLayout.java`（返回）、`LaunchActivity.java`（系统手势入口）、`MainTabsActivity.java`、`ViewPagerActivity.java`、`ViewPagerFixed.java`（tab），都在 `TMessagesProj/src/main/java/org/telegram/ui/` 下。

## 三段动画

- **曲线**：返回手势的 ease-out quint 取自 Telegram 的 `CubicBezierInterpolator.EASE_OUT_QUINT`，即 `cubic-bezier(0.23, 1, 0.32, 1)`；Here 的 `TabSlide` 用多项式 `1 − (1 − t)⁵`（两者形态很近，按需也可统一）。accelerate-decelerate 是 Android 默认插值，即 `cos((t + 1)π) / 2 + 0.5`。
- **位移 `T` 与 `I`**：`T` 是页面本身的位移（Telegram 的 `containerView`），`I` 是 Telegram 的 `innerTranslationX`，缩放和遮罩跟着它走。手势中 `T = I`；系统手势松手返回时，因为绘制平移减去了 `clamp(I, 0, 56dp)`，`T` 必须动画到 `屏宽 + 56dp` 页面才刚好滑出屏幕，而 `I` 动画到 `屏宽` 结束，让下层遮罩一直留到动画最后一帧。

### 系统返回手势

<figure class="diagram"><svg viewBox="0 0 640 330" role="img" aria-label="系统返回手势的三个阶段：静止；手势中页面缩到 90%，缩放中心离对侧 82dp、在手指高度，上一页变暗；松手后页面滑出" style="font-family:inherit"><defs><clipPath id="c20"><rect x="40" y="16" width="150" height="260" rx="16"/></clipPath></defs><defs><clipPath id="c21"><rect x="245" y="16" width="150" height="260" rx="16"/></clipPath></defs><defs><clipPath id="c22"><rect x="450" y="16" width="150" height="260" rx="16"/></clipPath></defs><g clip-path="url(#c20)"><rect x="40" y="16" width="150" height="260" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="54" y="32" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="54" y="58" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="54" y="84" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="54" y="110" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="54" y="136" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="54" y="162" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="176" y="40" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">当前页</text></g><rect x="40" y="16" width="150" height="260" rx="16" style="fill:none;stroke:var(--color-tx-3)"/><g clip-path="url(#c21)"><rect x="245" y="16" width="150" height="260" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="259" y="32" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="259" y="58" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="84" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="110" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="136" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="162" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="381" y="40" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">上一页</text><rect x="245" y="16" width="150" height="260" style="fill:#000;opacity:.3"/><g transform="translate(365 126) scale(0.9) translate(-365 -126)"><rect x="245" y="16" width="150" height="260" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="259" y="32" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="259" y="58" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="84" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="110" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="136" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="259" y="162" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="381" y="40" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">当前页</text></g></g><rect x="245" y="16" width="150" height="260" rx="16" style="fill:none;stroke:var(--color-tx-3)"/><circle cx="365" cy="126" r="4" style="fill:var(--color-tx)"/><line x1="365" y1="126" x2="365" y2="178" style="stroke:var(--color-tx-3);stroke-width:1;stroke-dasharray:3 3"/><text x="361" y="192" text-anchor="end" style="fill:var(--color-tx-2);font-size:11px">缩放中心</text><circle cx="257" cy="126" r="9" style="fill:none;stroke:var(--color-tx);stroke-width:1.5"/><g clip-path="url(#c22)"><rect x="450" y="16" width="150" height="260" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="464" y="32" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="464" y="58" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="84" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="110" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="136" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="162" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="586" y="40" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">上一页</text><rect x="450" y="16" width="150" height="260" style="fill:#000;opacity:.12"/><g transform="translate(70 0) translate(570 126) scale(0.9) translate(-570 -126)"><rect x="450" y="16" width="150" height="260" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="464" y="32" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="464" y="58" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="84" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="110" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="136" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="464" y="162" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="586" y="40" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">当前页</text></g></g><rect x="450" y="16" width="150" height="260" rx="16" style="fill:none;stroke:var(--color-tx-3)"/><defs><marker id="m2" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0,0 L10,5 L0,10 z" style="fill:var(--color-tx)"/></marker></defs><line x1="490" y1="146.0" x2="550" y2="146.0" style="stroke:var(--color-tx);stroke-width:2" marker-end="url(#m2)"/><text x="115.0" y="300" text-anchor="middle" style="fill:var(--color-tx);font-size:13px">静止</text><text x="320.0" y="300" text-anchor="middle" style="fill:var(--color-tx);font-size:13px">手势中</text><text x="320.0" y="318" text-anchor="middle" style="fill:var(--color-tx-3);font-size:11.5px">缩到 90%，不平移</text><text x="525.0" y="300" text-anchor="middle" style="fill:var(--color-tx);font-size:13px">松手返回</text><text x="525.0" y="318" text-anchor="middle" style="fill:var(--color-tx-3);font-size:11.5px">滑出，至少 380ms</text></svg><figcaption>系统返回手势：缩放中心离对侧 82dp、在手指的高度，下层页面加遮罩</figcaption></figure>

<figure class="video"><video src="https://image.hyoban.cc/posts/telegram-back/telegram-vs-here-edge.mp4" width="1080" height="1096" controls muted loop playsinline preload="metadata"></video><figcaption>左 Telegram（实机 13.3.1），右 Here：从屏幕边缘拖到一半后松手</figcaption></figure>

| 参数     | 值                                                                                                     |
| -------- | ------------------------------------------------------------------------------------------------------ |
| 起动阈值 | 进度 1.5%，之后从 0 重新计算                                                                           |
| 位移 T   | 手势中最多 56dp，按 standard decelerate `(0, 0, 0, 1)` 增长                                            |
| 缩放     | 随 I 从 1 降到 0.9；手势中只缩小，不平移                                                               |
| 缩放中心 | 横向离对侧 82dp，纵向在手指高度                                                                        |
| 圆角     | 屏幕自身的圆角（不可读时回退 28dp）                                                                    |
| 下层遮罩 | 黑色，`120/255 × min((屏宽 − I) ÷ 屏宽, 0.8)`                                                          |
| 松手返回 | `T → 屏宽 + 56dp`、`I → 屏宽`，`max(200ms × 剩余距离 ÷ 屏宽, 380ms)`（实际恒为 380ms），ease-out quint |
| 松手取消 | `T、I → 0`，`max(320ms × 距离 ÷ 屏宽, 320ms)`（实际恒为 320ms），ease-out quint                        |

Telegram 在 `animateBackEndAnimation` 里复用横滑的时长公式，只把下限抬到 380ms / 320ms；因为系统手势下 `距离 ≤ 56dp < 屏宽`，两项 `max(...)` 实际上都是常量。来源：[`LaunchActivity` 的 `LAZY_START`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/LaunchActivity.java#L786)；`ActionBarLayout` 的 [`onBackProgress`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1681)、[`drawChild`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1194)、[`animateBackEndAnimation`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1710)。

```text
手势中：  p' = clamp((progress − 0.015) / 0.985, 0, 1)
          T  = I = 56dp × standardDecelerate(p')
绘制：    scale        = 1 − 0.1 × clamp(I / 56dp, 0, 1)
          translationX = max(0, T − clamp(I, 0, 56dp))
          pivot        = (fromLeft ? 屏宽 − 82dp : 82dp, touchY)
          dimAlpha     = 120/255 × clamp((屏宽 − I) / 屏宽, 0, 0.8)
松手：    返回 → T: from → 屏宽 + 56dp，I: from → 屏宽（同曲线 380ms）；播完再 pop
          取消 → T, I: from → 0（320ms）
```

```mermaid 进度到位移：先过 1.5% 的阈值，再按 standard decelerate 长到 56dp；缩放 = 1 − 0.1 × T / 56dp
---
config:
  xyChart:
    height: 280
---
xychart
  x-axis "系统给的进度" ["0", "0.05", "0.1", "0.15", "0.2", "0.25", "0.3", "0.35", "0.4", "0.45", "0.5", "0.55", "0.6", "0.65", "0.7", "0.75", "0.8", "0.85", "0.9", "0.95", "1"]
  y-axis "位移 T（dp）" 0 --> 56
  line [0.0, 14.2, 23.1, 29.3, 34.1, 37.9, 41.1, 43.8, 46.0, 48.0, 49.6, 51.0, 52.2, 53.2, 54.0, 54.6, 55.2, 55.5, 55.8, 56.0, 56.0]
```

### 页面横滑

<figure class="video"><video src="https://image.hyoban.cc/posts/telegram-back/telegram-vs-here-swipe.mp4" width="1080" height="1096" controls muted loop playsinline preload="metadata"></video><figcaption>左 Telegram，右 Here：在页面中间横滑到屏宽的三分之二后松手</figcaption></figure>

| 参数       | 值                                                                                  |
| ---------- | ----------------------------------------------------------------------------------- |
| 起动       | 横向 ≥ 0.4cm，且 横向 ÷ 3 > 纵向                                                    |
| 手势中     | 一比一跟手，不缩放                                                                  |
| 判定返回   | 拖动 ≥ 屏宽/3，或（横向速度 ≥ 3500px/s 且 `\|vx\| ≥ \|vy\|`）；等价于源码的否定写法 |
| 速度单位   | 物理像素每秒，没按密度换算：同样的甩动，在密度高的屏幕上数值更大                    |
| 没起动就甩 | 松手时横向速度 ≥ 3500px/s 且大于纵向，且触摸未被消费，也直接起动并返回              |
| 松手返回   | `max(200ms × 剩余距离 ÷ 屏宽, 50ms)`，accelerate-decelerate                         |
| 松手取消   | `max(320ms × 距离 ÷ 屏宽, 120ms)`，accelerate-decelerate                            |

来源：`ActionBarLayout` 的 [`onTouchEvent`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1522)（[起动](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1549)、[判定](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1599)）、[`animateBackEndAnimation`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1710)。圆角和遮罩与系统手势相同。

```text
起动：      dx ≥ 0.4cm 且 dx / 3 > |dy|，且子组件未消费；起点重置为起动位置
手势中：    T = I = max(0, 手指 x − 起点 x)，scale = 1，translationX = T
没起动就甩：松手时 vx ≥ 3500 且 vx > |vy| 且未消费 → 立即起动并判为返回
已起动松手：back = T ≥ 屏宽/3 || (vx ≥ 3500 && |vx| ≥ |vy|)
            返回：T → 屏宽，max(200 × (屏宽 − T) / 屏宽, 50) ms，accelerate-decelerate
            取消：T → 0，    max(320 × T / 屏宽, 120) ms，accelerate-decelerate
```

```mermaid 页面横滑松手判定：已起动时拖够远或甩够快就返回，没起动但甩够快也算返回
flowchart TB
  A[松手] --> U{已起动？}
  U -- 否 --> F[横向速度 ≥ 3500px/s<br/>且大于纵向？]
  F -- 是 --> R[返回]
  F -- 否 --> N[无动作]
  U -- 是 --> B{拖动 ≥ 屏宽 / 3？}
  B -- 是 --> R
  B -- 否 --> C{横向速度 ≥ 3500px/s<br/>且不小于纵向？}
  C -- 是 --> R
  C -- 否 --> S[回弹]
```

### 点击 tab 切换

<figure class="diagram"><svg viewBox="0 0 640 330" role="img" aria-label="点击右侧的 tab：旧页向左移出，新页从右侧移入，两页相隔一个屏幕宽度" style="font-family:inherit"><defs><clipPath id="c6"><rect x="245" y="30" width="150" height="250" rx="16"/></clipPath></defs><g style="opacity:.35"><rect x="185.0" y="30" width="150" height="250" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="199.0" y="46" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="199.0" y="72" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="98" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="124" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="150" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="176" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="321.0" y="54" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">旧页</text><rect x="335.0" y="30" width="150" height="250" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="349.0" y="46" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="349.0" y="72" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="98" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="124" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="150" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="176" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="471.0" y="54" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">新页</text></g><g clip-path="url(#c6)"><rect x="185.0" y="30" width="150" height="250" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="199.0" y="46" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="199.0" y="72" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="98" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="124" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="150" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="199.0" y="176" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="321.0" y="54" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">旧页</text><rect x="335.0" y="30" width="150" height="250" rx="14" style="fill:var(--color-bg);stroke:var(--color-border)"/><rect x="349.0" y="46" width="67.5" height="9" rx="4" style="fill:var(--color-tx-3);opacity:.55"/><rect x="349.0" y="72" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="98" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="124" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="150" width="79.3" height="7" rx="3.5" style="fill:var(--color-border)"/><rect x="349.0" y="176" width="109.8" height="7" rx="3.5" style="fill:var(--color-border)"/><text x="471.0" y="54" text-anchor="end" style="fill:var(--color-tx-3);font-size:11px">新页</text></g><rect x="245" y="30" width="150" height="250" rx="16" style="fill:none;stroke:var(--color-tx)"/><defs><marker id="m6" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0,0 L10,5 L0,10 z" style="fill:var(--color-tx)"/></marker></defs><line x1="350.0" y1="300" x2="290.0" y2="300" style="stroke:var(--color-tx);stroke-width:2" marker-end="url(#m6)"/><text x="320.0" y="322" text-anchor="middle" style="fill:var(--color-tx-2);font-size:12px">两页一起左移，相隔一个屏宽</text><text x="260.0" y="24" text-anchor="middle" style="fill:var(--color-tx-3);font-size:11.5px">旧页：−屏宽 × p</text><text x="410.0" y="24" text-anchor="middle" style="fill:var(--color-tx-3);font-size:11.5px">新页：屏宽 × (1 − p)</text></svg><figcaption>点击右边的 tab：新页从右侧进来，p 在 320ms 里按 ease-out quint 从 0 到 1</figcaption></figure>

<figure class="video"><video src="https://image.hyoban.cc/posts/telegram-back/telegram-vs-here-tab.mp4" width="1080" height="1096" controls muted loop playsinline preload="metadata"></video><figcaption>左 Telegram，右 Here：点到另一个 tab 再点回来（内容已模糊）</figcaption></figure>

| 参数                | 值                                                  |
| ------------------- | --------------------------------------------------- |
| 移动                | 两页并排、相隔一个屏宽，新页从它的 tab 所在一侧滑入 |
| 时长                | 320ms，ease-out quint                               |
| 非首页 tab 上按返回 | 滑回首页，不退出                                    |

来源：[`ViewPagerActivity.getManualScrollDuration`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ViewPagerActivity.java#L529)、[`ViewPagerFixed.scrollToPosition`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/Components/ViewPagerFixed.java#L255)、[`MainTabsActivity.onBackPressed`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/MainTabsActivity.java#L819)。

```text
forward = 新 tab 的序号 > 旧 tab 的序号
进度 p：0 → 1，320ms，ease-out quint
旧页 translationX = −(forward ? 1 : −1) × 屏宽 × p
新页 translationX =  (forward ? 1 : −1) × 屏宽 × (1 − p)
```

## 在 Compose 中实现

下面的代码是节选，省略了 import 和项目里的其他部分。完整的文件在 Here 的仓库里：[BackPreview.kt](https://github.com/hyoban/hyoban.cc/blob/main/apps/android/app/src/main/kotlin/cc/hyoban/moments/ui/BackPreview.kt)（返回控制器、页面绘制、页面横滑）、[TabSlide.kt](https://github.com/hyoban/hyoban.cc/blob/main/apps/android/app/src/main/kotlin/cc/hyoban/moments/ui/TabSlide.kt)、[MomentsApp.kt](https://github.com/hyoban/hyoban.cc/blob/main/apps/android/app/src/main/kotlin/cc/hyoban/moments/ui/MomentsApp.kt)（接入 NavDisplay 和 tab）、[Navigation.kt](https://github.com/hyoban/hyoban.cc/blob/main/apps/android/app/src/main/kotlin/cc/hyoban/moments/ui/Navigation.kt)（每个 tab 一个返回栈）、[MainActivity.kt](https://github.com/hyoban/hyoban.cc/blob/main/apps/android/app/src/main/kotlin/cc/hyoban/moments/MainActivity.kt)。

### 结构

页面要在被 pop 之前播完自己的离开动画，所以由自己的控制器接管返回：

1. 把 Navigation 的返回处理（`NavigationBackHandler`）放在一个独立的 `NavigationEventDispatcher` 上，只由自己的代码通过 `DirectNavigationEventInput` 喂事件。系统手势和页面横滑都先到 app 级别的 `BackGesture.handler`；页面自己的 `BackHandler`（有草稿时先问一句、关掉查看器）也在 app 级别，注册得比它晚，先拿到返回。
2. `NavDisplay` 的预测式过渡只用来同时保留两个页面（`fadeIn(initialAlpha = 1f)` 和 `fadeOut(targetAlpha = 1f)`，`HOLD_MS = 1500` 只需长于松手后的滑出动画；手指按住期间 Navigation 按 `progress` seek，不会自己播完）。页面的位置、缩放和遮罩，由每个页面读控制器的状态自己画。
3. 返回的动画播放完，页面已经在屏幕外，再告诉 Navigation「完成」。

```mermaid 返回事件的流向：Navigation 只从 BackGesture 听到返回
flowchart TB
  A[系统返回手势] --> B[App 级 dispatcher]
  C[在页面上横滑<br/>swipeBack] --> B
  B -- 先给 --> G[页面自己的 BackHandler]
  B -- 页面不处理时 --> D[BackGesture.handler<br/>算出位移 T，页面按 T 自己画]
  D --> E[Navigation 自己的 dispatcher<br/>DirectNavigationEventInput]
  E --> F[NavDisplay：两页同时保留]
```

```mermaid 先播完再 pop：被 pop 的页面很快就不再绘制，自己画的动画要在这之前播完
sequenceDiagram
  participant F as 手指
  participant B as BackGesture
  participant N as NavDisplay
  alt 松手就把「完成」交给 Navigation
    F->>N: 松手，立即「完成」
    Note over N: pop，页面约 60ms 后停止绘制，自己画的滑出被截断
  else 接管后
    F->>B: 松手
    Note over B: 页面滑出，至少 380ms
    B->>N: 进度 1，然后「完成」
    Note over N: pop，页面已在屏幕外
  end
```

### 返回控制器 BackGesture

`BackGesture` 收下两种手势，算出位移 T，松手后播完离开动画再通知 Navigation。它的 `handler` 注册到 app 级别的 dispatcher，`swipeInput` 也加在那里；`input` 加到 Navigation 自己的 dispatcher 上。手势开始时，`pages` 从返回栈给出离开和回来的两个页面 id；返回 null 表示这一下由 Navigation 自己播（比如详情页缩回卡片的共享元素过渡），控制器把事件原样转发。

<details>
<summary>BackPreview.kt · BackGesture（159 行）</summary>

```kotlin
@Stable
class BackGesture(
    private val scope: CoroutineScope,
    private val input: DirectNavigationEventInput,       // 加在 Navigation 自己的 dispatcher 上
    private val swipeInput: DirectNavigationEventInput,  // 加在 app 级别的 dispatcher 上，页面横滑从这里进
    private val pages: () -> Pair<String, String>?,      // 离开的页面 id 和回来的页面 id
    private val width: () -> Float,                      // 屏宽，px
    private val density: Float,
) {
    enum class Phase { Idle, Under, Leaving, Settling }

    var phase by mutableStateOf(Phase.Idle); private set
    var onPage = false; private set                      // 页面横滑，而不是系统手势
    var fromLeft = true; private set
    var touchY = Float.NaN; private set
    // 必须是 State：绘制层要在它变化时重画
    var leaving by mutableStateOf<String?>(null); private set
    var arriving by mutableStateOf<String?>(null); private set

    private var translation by mutableFloatStateOf(0f)
    private val after = Animatable(0f)
    // 松手时 T 的起点和终点，以及 innerTranslationX 的终点
    private var afterFrom = 0f
    private var afterTo = 0f
    private var innerTo = 0f
    private var running: Job? = null
    private var startX = 0f
    private var swiping = false                          // 正经由 swipeInput 进来的是页面横滑
    private val shift get() = 56f * density

    val active get() = phase == Phase.Under || running?.isActive == true

    /** 注册在 app 级别的 dispatcher 上，有页面可返回时启用 */
    val handler = object : NavigationEventHandler<Info>(Info, false) {
        override fun onBackStarted(event: NavigationEvent) = start(page = swiping, event)
        override fun onBackProgressed(event: NavigationEvent) = move(event)
        override fun onBackCompleted() {
            when {
                phase == Phase.Under && !onPage -> release(back = true)
                // 返回键：之前没有手势，直接让 Navigation 返回
                phase == Phase.Idle -> input.backCompleted()
            }
        }
        override fun onBackCancelled() { if (phase == Phase.Under && !onPage) release(back = false) }
    }

    // 页面横滑也走 app 级别的 dispatcher，页面自己的返回处理照样先拿到
    fun swipeStart(event: NavigationEvent) { swiping = true; swipeInput.backStarted(event); swiping = false }
    fun swipeMove(event: NavigationEvent) = swipeInput.backProgressed(event)
    fun swipeEnd(back: Boolean) {
        val ours = phase == Phase.Under && onPage
        if (back) swipeInput.backCompleted() else swipeInput.backCancelled()
        if (ours) release(back)
    }

    private fun start(page: Boolean, event: NavigationEvent) {
        if (active) running?.cancel()
        onPage = page
        fromLeft = page || event.swipeEdge != NavigationEvent.EDGE_RIGHT
        touchY = event.touchY
        startX = event.touchX
        translation = 0f
        phase = Phase.Under
        val moved = pages()
        leaving = moved?.first
        arriving = moved?.second
        input.backStarted(event)
    }

    private fun move(event: NavigationEvent) {
        if (phase != Phase.Under) return
        translation = if (onPage) {
            max(0f, event.touchX - startX)
        } else {
            val p = max(0f, event.progress - 0.015f) / 0.985f
            shift * STANDARD_DECELERATE.transform(p.coerceIn(0f, 1f))
        }
        input.backProgressed(event)
    }

    private fun release(back: Boolean) {
        if (phase != Phase.Under) return
        if (leaving == null) {
            // 由 Navigation 自己播的返回（共享元素过渡等），原样转发
            if (back) input.backCompleted() else input.backCancelled()
            phase = Phase.Idle
            return
        }
        // UNDISPATCHED：在当前帧就设好起点
        running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!back) {
                input.backProgressed(NavigationEvent(progress = 0f))
                input.backCancelled()
            }
            val from = translation
            val w = width()
            val predictive = !onPage
            val to = if (back) w + if (predictive) shift else 0f else 0f
            val ms = if (back) max(200f / w * abs(w - from), if (predictive) 380f else 50f)
                     else max(320f / w * from, if (predictive) 320f else 120f)
            afterFrom = from
            afterTo = to
            innerTo = if (back) w else 0f
            phase = if (back) Phase.Leaving else Phase.Settling
            try {
                after.snapTo(from)
                after.animateTo(to, tween(ms.toInt(), easing = if (predictive) EASE_OUT_QUINT else ACCELERATE_DECELERATE))
            } finally {
                translation = after.value
                if (back) {
                    // 页面已经在屏幕外，此时才让 Navigation pop
                    input.backProgressed(NavigationEvent(progress = 1f))
                    input.backCompleted()
                } else {
                    phase = Phase.Idle
                }
            }
        }
    }

    /** 普通的前进、点击返回时调用 */
    fun clear() {
        if (active) return
        leaving = null; arriving = null; phase = Phase.Idle
    }

    fun translation() = when (phase) {
        Phase.Idle -> 0f
        Phase.Under -> translation
        else -> after.value
    }

    /**
     * Telegram 的 innerTranslationX：手势中等于 T；松手后和 T 同一条曲线，但终点是屏宽，
     * 所以离开时遮罩一直留到动画结束
     */
    fun inner() = when (phase) {
        Phase.Idle, Phase.Under -> translation()
        else -> if (afterTo == afterFrom) innerTo
                else afterFrom + (after.value - afterFrom) * (innerTo - afterFrom) / (afterTo - afterFrom)
    }

    /** 离开的页面在位移 t、innerTranslationX 为 inner 时的缩放和横移 */
    fun drawn(t: Float, inner: Float) =
        if (onPage) 1f to t
        else (1f - 0.1f * (inner / shift).coerceIn(0f, 1f)) to max(0f, t - inner.coerceIn(0f, shift))

    object Info : NavigationEventInfo()

    companion object {
        val STANDARD_DECELERATE = CubicBezierEasing(0f, 0f, 0f, 1f)
        val EASE_OUT_QUINT = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
        val ACCELERATE_DECELERATE = Easing { (cos((it + 1) * PI) / 2.0 + 0.5).toFloat() }

        const val HOLD_MS = 1500
        val HOLD_IN = fadeIn(tween(HOLD_MS, easing = LinearEasing), initialAlpha = 1f)
        val HOLD_OUT = fadeOut(tween(HOLD_MS, easing = LinearEasing), targetAlpha = 1f)
    }
}
```

</details>

### 页面绘制 backPreview

套在每个页面的最外层，`id` 是这个页面在返回栈里的 id（和 `pages` 给出的一致）。离开的页面按 T 缩放、平移和裁圆角；回来的页面盖遮罩。

<details>
<summary>BackPreview.kt · Modifier.backPreview（27 行）</summary>

```kotlin
@Composable
fun Modifier.backPreview(gesture: BackGesture, id: String): Modifier {
    val corner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        LocalView.current.rootWindowInsets
            ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat()
    } else null
    return drawWithContent {
        drawContent()
        // 先读 phase，再比较 id：在读到任何 State 之前 return，这一层就永远不会重画
        if (gesture.phase == BackGesture.Phase.Idle || id != gesture.arriving) return@drawWithContent
        val t = gesture.inner()
        val dim = 120f / 255f * ((size.width - t) / size.width).coerceIn(0f, 0.8f)
        if (dim > 0f) drawRect(Color.Black.copy(alpha = dim))
    }.graphicsLayer {
        if (gesture.phase == BackGesture.Phase.Idle || id != gesture.leaving) return@graphicsLayer
        val t = gesture.translation()
        if (t <= 0f) return@graphicsLayer
        val (scale, x) = gesture.drawn(t, gesture.inner())
        val pivot = 82.dp.toPx() / size.width
        val y = gesture.touchY.takeIf { !it.isNaN() }?.let { it / size.height } ?: 0.5f
        transformOrigin = TransformOrigin(if (gesture.fromLeft) 1f - pivot else pivot, y.coerceIn(0f, 1f))
        scaleX = scale; scaleY = scale
        translationX = x
        shape = RoundedCornerShape(corner ?: 28.dp.toPx())
        clip = true
    }
}
```

</details>

### 页面横滑 swipeBack

只加在被推入的页面上，不要加在 `NavDisplay` 上。`edges` 返回系统手势区的左右宽度，屏幕边缘留给系统手势。横滑通过 `swipeStart`、`swipeMove`、`swipeEnd` 交给 app 级别的 dispatcher，和系统手势走同一条路。

<details>
<summary>BackPreview.kt · Modifier.swipeBack（54 行）</summary>

```kotlin
fun Modifier.swipeBack(gesture: BackGesture, edges: () -> Pair<Float, Float>, canGoBack: () -> Boolean) = composed {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // 页面在手指下面移动，必须换算成屏幕坐标
    fun screenX(local: Offset) = coordinates?.takeIf { it.isAttached }?.localToRoot(local)?.x ?: local.x
    onPlaced { coordinates = it }.pointerInput(gesture) {
        val slop = 0.4f / 2.54f * density * 160f      // 0.4cm
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!canGoBack() || gesture.active) return@awaitEachGesture
            val downX = screenX(down.position)
            val (left, right) = edges()
            // 屏幕边缘留给系统手势
            if (downX < left || downX > size.width - right) return@awaitEachGesture
            val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, Offset(downX, down.position.y)) }
            var tracking = false
            var finished = false
            var from = downX
            fun event(x: Float, y: Float) = NavigationEvent(
                swipeEdge = NavigationEvent.EDGE_LEFT,
                progress = ((x - from) / size.width).coerceIn(0f, 1f), touchX = x, touchY = y,
            )
            fun begin(x: Float, y: Float) { tracking = true; from = x; gesture.swipeStart(event(x, y)) }
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val x = screenX(change.position)
                    velocity.addPosition(change.uptimeMillis, Offset(x, change.position.y))
                    if (!change.pressed) {
                        val v = velocity.calculateVelocity()
                        if (!tracking && v.x >= 3500f && v.x > abs(v.y) && !change.isConsumed && !gesture.active) {
                            begin(x, change.position.y)
                        }
                        if (tracking) {
                            finished = true
                            gesture.swipeEnd(back = !((x - from) < size.width / 3f && (v.x < 3500f || abs(v.x) < abs(v.y))))
                        }
                        break
                    }
                    if (!tracking) {
                        // 子组件（横向列表、地图、滑块）已经消费了，就不是返回
                        if (change.isConsumed || gesture.active) break
                        val dx = x - downX
                        val dy = change.position.y - down.position.y
                        if (dx >= slop && dx / 3f > abs(dy)) begin(x, change.position.y) else continue
                    }
                    change.consume()
                    gesture.swipeMove(event(x, change.position.y))
                }
            } finally {
                if (tracking && !finished) gesture.swipeEnd(back = false)
            }
        }
    }
}
```

</details>

### 接入 NavDisplay

`NavDisplay` 的简单重载会在当前的 dispatcher 上注册自己的返回处理，页面也在同一个 dispatcher 下。这里要把两者分开，所以用拆开的 API：`rememberSceneState` 和 `rememberNavigationEventState` 算出场景，只把 `NavigationBackHandler` 放进 Navigation 自己的 dispatcher，页面仍在 app 级别。返回栈是一个 `SnapshotStateList`，页面数一眼可见，不用再读 Navigation 的内部状态。

<details>
<summary>MomentsApp.kt · 接入 NavDisplay 与构造 swipeBack（81 行）</summary>

```kotlin
// 返回栈：同一个路由可以在栈里出现两次，所以每个页面有自己的 id
class Page(val route: Any, val id: String = UUID.randomUUID().toString())
val backStack = remember { mutableStateListOf(Page(Home)) }

val scope = rememberCoroutineScope()
val width by rememberUpdatedState(LocalWindowInfo.current.containerSize.width.toFloat())
val density = LocalDensity.current

// Navigation 自己的 dispatcher，只接受我们的输入
val navEvents = remember {
    object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }
}
val input = remember { DirectNavigationEventInput() }
DisposableEffect(navEvents) {
    navEvents.navigationEventDispatcher.addInput(input)
    onDispose {
        navEvents.navigationEventDispatcher.removeInput(input)
        navEvents.navigationEventDispatcher.dispose()
    }
}

// 系统手势和页面横滑都在 app 级别的 dispatcher 上接住
val appEvents = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
val swipeInput = remember { DirectNavigationEventInput() }
DisposableEffect(appEvents) {
    appEvents?.addInput(swipeInput)
    onDispose { appEvents?.removeInput(swipeInput) }
}
val gesture = remember(density) {
    BackGesture(
        scope, input, swipeInput,
        // 有共享元素过渡的返回在这里返回 null，交给 Navigation 自己播
        pages = { backStack.getOrNull(backStack.lastIndex - 1)?.let { backStack.last().id to it.id } },
        width = { width },
        density = density.density,
    )
}
// 先注册：页面自己的 BackHandler 注册在它之后，排在它前面
DisposableEffect(appEvents, gesture) {
    appEvents?.addHandler(gesture.handler)
    onDispose { gesture.handler.remove() }
}
val canGoBack = backStack.size > 1
SideEffect { gesture.handler.isBackEnabled = canGoBack }

// 构造被推入页面的横滑 Modifier：屏幕边缘（至少 24dp）留给系统手势
val edgesNow by rememberUpdatedState(WindowInsets.systemGestures)
val densityNow by rememberUpdatedState(density)
val directionNow by rememberUpdatedState(LocalLayoutDirection.current)
val canGoBackNow by rememberUpdatedState(canGoBack)
val swipeBack = remember(gesture) {
    Modifier.swipeBack(
        gesture,
        edges = {
            val least = with(densityNow) { 24.dp.toPx() }
            maxOf(least, edgesNow.getLeft(densityNow, directionNow).toFloat()) to
                maxOf(least, edgesNow.getRight(densityNow, directionNow).toFloat())
        },
        canGoBack = { canGoBackNow },
    )
}

val entries = rememberDecoratedNavEntries(
    backStack.toList(),
    listOf(rememberSaveableStateHolderNavEntryDecorator()),
) { page -> NavEntry(page, contentKey = page.id) { PageFrame(page) } }
val sceneState = rememberSceneState(entries, listOf(SinglePaneSceneStrategy()), onBack = { backStack.removeLastOrNull() })
val navState = rememberNavigationEventState(sceneState)
// 只有 Navigation 的返回处理放进自己的 dispatcher
CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides navEvents) {
    NavigationBackHandler(sceneState, navState, onBackCompleted = { backStack.removeLastOrNull() })
}
NavDisplay(
    sceneState, navState,
    // 换成你原来的进入和返回动画
    transitionSpec = { gesture.clear(); slideInHorizontally { it } togetherWith slideOutHorizontally { -it / 4 } },
    popTransitionSpec = { gesture.clear(); slideInHorizontally { -it / 4 } togetherWith slideOutHorizontally { it } },
    predictivePopTransitionSpec = { _ -> BackGesture.HOLD_IN togetherWith BackGesture.HOLD_OUT },
)
```

</details>

每个页面最外层（上面的 `PageFrame`）：

```kotlin
Box(Modifier.fillMaxSize().backPreview(gesture, page.id).then(if (isTabRoot) Modifier else swipeBack)) {
    content(page.route)
}
```

有共享元素过渡的页面（比如卡片展开成详情页），让 `pages` 返回 null，并在 `predictivePopTransitionSpec` 里返回原来的过渡，控制器会把事件原样转发给 Navigation。

在 `MainActivity` 里加上：

```kotlin
override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    // 部分系统（ColorOS）不重设一次就不发返回进度
    window.attributes = window.attributes
}
```

### 点击切换 TabSlide

要让新旧两个 tab 并排滑过，旧页不能在导航瞬间就退出组合。Here 的层级是把访问过的 tab 页面留在 `NavDisplay` 下层的常驻 `Layout` 里（`Box { KeptTabsLayer(...); NavDisplay(...) }`）：`NavDisplay` 里 tab 的首页只做空占位和返回遮罩，且 tab 之间的进出过渡设为 `EnterTransition.None / ExitTransition.None`。每个 tab 有自己的返回栈，点 tab 只换显示哪一个；所有 tab 的栈都用 `rememberDecoratedNavEntries` 装饰，不显示的 tab 里被推入的页面也保留状态，切回来还在。每个后台 tab 用 `rememberNavigationEventDispatcherOwner(enabled = route == active)` 屏蔽自己的 `BackHandler`。

点击 tab 时先导航，再让新旧两页一起滑。隐藏过的页面重新显示后，头几帧可能要 40–200ms；不等的话，320ms 的动画会在一两帧里放完。所以先等到帧间隔回到 20ms 以内（最多等 200ms），再开始滑。

<details>
<summary>TabSlide.kt · TabSlide（44 行）</summary>

```kotlin
@Stable
class TabSlide(private val scope: CoroutineScope, private val go: (Any) -> Unit) {
    var from by mutableStateOf<Any?>(null); private set
    var to by mutableStateOf<Any?>(null); private set
    private var forward = true
    private val progress = Animatable(0f)
    private var running: Job? = null

    fun offset(route: Any?, width: Float): Float {
        if (route == null || from == null) return 0f
        val side = if (forward) 1f else -1f
        return when (route) {
            from -> -side * width * progress.value
            to -> side * width * (1f - progress.value)
            else -> 0f
        }
    }

    fun tap(current: Any, route: Any, isForward: Boolean) {
        running?.cancel()
        go(route)                       // 立即导航，新页面才会存在
        from = current; to = route; forward = isForward
        running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                progress.snapTo(0f)
                // 新页面显示后的头几帧要重新布局，可能比整个动画还长：等帧间隔恢复（最多 200ms）再开始
                val start = withFrameNanos { it }
                var last = start
                while (true) {
                    val now = withFrameNanos { it }
                    if (now - last < 20_000_000L || now - start > 200_000_000L) break
                    last = now
                }
                progress.animateTo(1f, tween(320, easing = EASE_OUT_QUINT))
            } finally {
                from = null; to = null
            }
        }
    }

    companion object {
        val EASE_OUT_QUINT = Easing { t -> 1f - (1f - t).let { it * it * it * it * it } }
    }
}
```

</details>

放置 tab 页面的 `Layout` 里，同时放置当前页和正在移动的两页，位移在绘制阶段设置，不每帧重新布局：

```kotlin
Layout(content = { routes.forEach { route -> key(route) { TabPage(route) } } }) { measurables, constraints ->
    val placed = routes.indices
        .filter { routes[it] == shown || routes[it] == slide.from || routes[it] == slide.to }
        .map { it to measurables[it].measure(constraints) }
    layout(constraints.maxWidth, constraints.maxHeight) {
        placed.forEach { (i, placeable) ->
            placeable.placeWithLayer(0, 0) { translationX = slide.offset(routes[i], size.width) }
        }
    }
}
```

非首页 tab 上的返回，最简单的做法是松手后播一次点击时的滑动（Telegram 就是这样）；想让它跟手，见[下一节](#比-telegram-多做的tab-上的预测式返回)：

```kotlin
BackHandler(enabled = !canGoBack && current != null && current != firstTab) {
    slide.tap(current, firstTab, isForward = false)
}
```

## 比 Telegram 多做的：tab 上的预测式返回

Telegram 只给被推入的页面做预测式返回：`ActionBarLayout.onBackStarted` 在[只剩一个页面时直接返回 `false`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java#L1649)，非首页 tab 上的返回由 [`MainTabsActivity.onBackPressed`](https://github.com/DrKLO/Telegram/blob/378037ad3c81fe838d8e16fbf3af0b4b58e9f0df/TMessagesProj/src/main/java/org/telegram/ui/MainTabsActivity.java#L819) 在松手后才把 pager 滚回第一页。拖动时页面一动不动，只有系统的小箭头。首页 tab 上也一样：Telegram 自己接着返回，拖动时不动，松手才关闭 app，没有系统回到桌面的预览。

<figure class="video"><video src="https://image.hyoban.cc/posts/telegram-back/telegram-vs-here-tab-back.mp4" width="1080" height="1096" controls muted loop playsinline preload="metadata"></video><figcaption>左 Telegram，右 Here：先在非首页 tab 上返回，再在首页 tab 上返回离开 app（内容已模糊）</figcaption></figure>

Here 让这一下也跟手，用的是点击 tab 时的那套并排滑动，节奏借用推入页面的系统手势：

| 时机         | 表现                                                         |
| ------------ | ------------------------------------------------------------ |
| 拖动         | 首页 tab 从左边跟着进来，当前页同步右移，最多 56dp           |
| 松手         | 这时才导航到首页 tab，从当前位置滑完，320ms，ease-out quint  |
| 取消         | 滑回原处，320ms，ease-out quint                              |
| 没有手势进度 | 返回键、不发进度的系统：松手后播一次点击时的滑动             |
| 首页 tab 上  | 不接管返回，让系统画回到桌面的预览（整个窗口缩小），离开 app |

```text
拖动：    p' = max(0, progress − 0.015) / 0.985
          q  = 56dp × standardDecelerate(p') / 屏宽   // 同推入页面
          首页   translationX = −屏宽 × (1 − q)
          当前页 translationX = 屏宽 × q
松手返回： 导航到首页，q → 1，320ms，ease-out quint
取消：    q → 0，320ms，ease-out quint
```

首页 tab 的页面要已经在常驻层里（访问过一次）才有东西可滑；直接打开在别的 tab 上、首页还没加载过时，退回松手后播一次点击时的滑动。

`TabSlide` 加一个跟手的状态，`offset` 在拖动时读它：

<details>
<summary>TabSlide.kt · 跟随返回手势（37 行）</summary>

```kotlin
// TabSlide 里新增
private var dragging by mutableStateOf(false)
private var dragged by mutableFloatStateOf(0f)

fun offset(route: Any?, width: Float): Float {
    if (route == null || from == null) return 0f
    val side = if (forward) 1f else -1f
    val p = if (dragging) dragged else progress.value
    return when (route) {
        from -> -side * width * p
        to -> side * width * (1f - p)
        else -> 0f
    }
}

fun backStart(current: Any, route: Any) {
    running?.cancel()
    from = current; to = route; forward = false
    dragged = 0f; dragging = true
}

fun backMove(fraction: Float) { if (dragging) dragged = fraction.coerceIn(0f, 1f) }

fun backEnd(back: Boolean) {
    if (!dragging) return
    val route = to ?: return
    val start = dragged
    if (back) go(route)               // 松手才导航
    running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            progress.snapTo(start); dragging = false
            progress.animateTo(if (back) 1f else 0f, tween(320, easing = EASE_OUT_QUINT))
        } finally {
            dragging = false; from = null; to = null
        }
    }
}
```

</details>

用一个注册在 app 级别 dispatcher 上的 handler 替换上面的 `BackHandler`。它和原来的 `BackHandler` 注册在同一个位置，页面自己的返回（查看器、菜单、后台 tab 的）照样排在它前面：

<details>
<summary>MomentsApp.kt · tab 上的返回（36 行）</summary>

```kotlin
val currentTab by rememberUpdatedState(current)
val tabBack = remember(slide, density) {
    object : NavigationEventHandler<TabSlide.Info>(TabSlide.Info, false) {
        var moving = false   // 首页的页面在常驻层里，才有东西可滑

        override fun onBackStarted(event: NavigationEvent) {
            val from = currentTab ?: return
            moving = keptTabs.byRoute[firstTab]?.content != null
            if (moving) slide.backStart(from, firstTab)
        }

        override fun onBackProgressed(event: NavigationEvent) {
            if (!moving) return
            val p = (max(0f, event.progress - 0.015f) / 0.985f).coerceIn(0f, 1f)
            val shift = 56f * density.density * STANDARD_DECELERATE.transform(p)
            slide.backMove(shift / windowWidth)
        }

        override fun onBackCompleted() {
            if (moving) slide.backEnd(back = true)
            else currentTab?.let { slide.tap(it, firstTab, isForward = false) }
            moving = false
        }

        override fun onBackCancelled() {
            if (moving) slide.backEnd(back = false)
            moving = false
        }
    }
}
DisposableEffect(appEvents, tabBack) {
    appEvents.addHandler(tabBack)
    onDispose { tabBack.remove() }
}
// 首页 tab 上不启用：让系统画回到桌面的预览
SideEffect { tabBack.isBackEnabled = !canGoBack && current != null && current != firstTab }
```

</details>

## 检查清单

每条先写看到的现象，再写原因和做法；括号里是依据。除「边缘打架」一条按代码推演外，其余都在 Here 上实测遇到并确认过。

### 接入时必查（宿主配置与层级）

- **后台的 tab 页面还会吃掉返回。** activity 1.13 的 `BackHandler` 优先使用 `LocalNavigationEventDispatcherOwner`，找不到才用 `LocalOnBackPressedDispatcherOwner`（反编译 `BackHandlerKt`），所以替换后者已经屏蔽不了。给后台页面提供 `rememberNavigationEventDispatcherOwner(enabled = route == active)`。
- **系统返回手势时页面完全不动。** ColorOS 不发返回进度：系统日志里只有 `dispatchOnBackStarted` 和之后的取消或完成（在另一个 Compose 应用里确认）。在 `MainActivity.onAttachedToWindow` 里执行 `window.attributes = window.attributes` 后才收到。
- **tab 页面上什么都点不了。** `pointerInput` 放在了 `NavDisplay` 上，而常驻 tab 页面画在它下面，它拿走了整个屏幕的触摸（实测）。`swipeBack` 必须加在被推入的页面自己身上。
- **边缘滑动时两个手势打架。** 屏幕边缘属于系统手势。页面横滑不处理系统手势区（`WindowInsets.systemGestures`，有的系统报告为 0，至少留 24dp），也不在系统手势进行中开始。

### 代码里的防坑约束（重构时不要删）

- **长滑被判成取消。** 手势挂在会移动的页面上，用页面坐标量手指，读数会前后跳动（日志里是 415、442、441、482、454……）。用 `localToRoot` 换算成屏幕坐标。
- **松手后页面滑到一半就消失。** 把「完成」交给 Navigation 后约 60ms，离开的页面就停止绘制，与过渡还剩多少时长无关（应用日志）。离开动画必须在 pop 之前播完。
- **系统手势松手后，遮罩比 Telegram 先消失。** 遮罩若用页面位移 T，因 T 终点是 `屏宽 + 56dp`，越过屏宽时遮罩就没了（并排录屏：约 100ms，Telegram 约 250ms）。遮罩和缩放必须跟 `innerTranslationX`（终点为屏宽）走。
- **页面不动，加了调试日志反而正常。** `graphicsLayer` / `drawWithContent` 里在读到任何 State 之前就 return 了，这一层之后不会再重画。页面 id 这类会变的值要放进 State，并先读 `phase`。
- **点 tab 时新页面直接出现，没有滑动。** 隐藏后再显示的页面，头几帧的 UI 线程耗时 40–200ms（`gfxinfo framestats`），320ms 的动画在一两帧里就放完了。等帧间隔回到 20ms 以内再开始滑。
- **按返回键没有反应。** 返回键不经过 started 和 progress，只发一次 completed。`handler` 在 `Idle` 时要直接转给 Navigation（迁移到 Navigation 3 时漏掉过，adb 实测）。

### 正常系统表现（不是 bug）

- **卡片起步时几乎不动。** 即使发了进度，起步阶段也很小：手指到屏幕边缘 88px 处时约 0.04（应用日志）。这是系统的行为，Telegram 的 1.5% 阈值和 56dp 上限照样用。

## 与 Telegram 的差异

文中的代码和 Telegram 有这些不同，需要完全一致时按需补上：

- **0.4cm 的换算。** Telegram 用屏幕的实际 `xdpi`，文中代码用 `density × 160`。
- **缩放中心在哪一侧。** Telegram 按手指在屏幕左半还是右半判断，文中代码按系统给的 `swipeEdge` 判断。
- **系统不发进度时。** Telegram 只有收到过进度才用 380ms、320ms 和 ease-out quint，否则退回横滑的 50ms、120ms 下限和 accelerate-decelerate；文中代码的系统手势总用前者。
- **起动时收起键盘。** Telegram 开始横滑时会收起键盘，文中代码没有。
- **哪些页面能横滑。** Telegram 由每个页面的 `isSwipeBackEnabled`、`canBeginSlide` 决定；文中代码对所有被推入的页面开启，靠「子组件消费了触摸就不处理」避开横向列表和地图。
- **Android 12 以下。** Telegram 在页面边缘画一条阴影代替圆角裁剪，文中代码假设 Android 12+。
- **tab。** Telegram 还能横滑切换 tab，tab 栏的选中态跟着页面位置走；文中只实现了点击。反过来，非首页 tab 上的返回手势跟手，是 Telegram 没有的（[见上](#比-telegram-多做的tab-上的预测式返回)）。

## 验证

宿主机需要 `adb`，动画曲线提取另需 `ffmpeg` 和 `ffprobe`。先取屏幕尺寸和包名：

```bash
read W H <<<"$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | tr x ' ')"
PKG=com.example.app
```

**拖到一半的样子。** 在手机上注入一次停在半路的横滑并截图，截图在手机上完成，不受 adb 传输延迟影响：

```bash
Y=$((H / 2))
adb shell "input motionevent DOWN $((W / 3)) $Y; \
  input motionevent MOVE $((W / 2)) $Y; input motionevent MOVE $((W * 2 / 3)) $Y; \
  sleep 0.3; screencap -p /sdcard/mid.png; input motionevent UP $((W * 2 / 3)) $Y"
adb pull /sdcard/mid.png
```

通过标准：`mid.png` 里当前页右移约屏宽的 1/3、没有缩放、四角带圆角，左侧露出变暗的上一页。

**动画曲线。** 录下一次返回，从每一帧取屏幕中间的一行像素，按帧从上到下拼成一张图：页面边缘在图里画出的线就是位移随时间的曲线，每行是一帧。

```bash
adb shell screenrecord --time-limit 4 /sdcard/back.mp4 &
sleep 1 && adb shell input swipe $((W / 3)) $((H / 2)) $((W * 5 / 6)) $((H / 2)) 120
wait && adb pull /sdcard/back.mp4
ffmpeg -loglevel error -i back.mp4 -vf "format=gray,crop=iw:1:0:ih/2" -f rawvideo rows.raw
VW=$(ffprobe -v error -select_streams v -show_entries stream=width -of csv=p=0 back.mp4)
{ printf 'P5\n%d %d\n255\n' "$VW" $(($(wc -c < rows.raw) / VW)); cat rows.raw; } > rows.pgm
```

通过标准：`rows.pgm` 里页面左缘应当平滑连续地斜向右侧直到完全出屏，且左侧下层区域的亮度随位移同步变亮到最后一帧；如果曲线走到半路突然断掉，说明 pop 过早截断了动画。

**帧耗时。** 先清零，操作一次，再读每帧的时间戳：

```bash
adb shell dumpsys gfxinfo $PKG reset
# 在手机上点一次 tab 或返回一次
adb shell dumpsys gfxinfo $PKG framestats | grep -A200 "PROFILEDATA"
```

UI 线程耗时看每行的 `SyncQueued − HandleInputStart`，整帧看 `FrameCompleted − IntendedVsync`（单位纳秒）。通过标准：动画开始后的各帧应稳定在帧预算内（60Hz ≤ 16.6ms，120Hz ≤ 8.3ms）；若切 tab 最初几帧超过 40ms，`TabSlide` 的 20ms 帧稳等待应把滑动推迟到这些重帧之后。

adb 注入的快速甩动，速度估算不可靠，3500px/s 的甩动阈值要用真手指测。

## 附录：Navigation Compose 接入

Here 在迁移到 Navigation 3 之前用的是 Navigation Compose（`androidx.navigation:navigation-compose:2.10+`）。三段动画、`backPreview`、`TabSlide` 和检查清单都不变，换的只是控制器和 Navigation 之间的接法。完整的 Nav2 版本见 [ec287f6b 的 BackPreview.kt](https://github.com/hyoban/hyoban.cc/blob/ec287f6b5d3f864c15a13cf1ede5acb2eafe0f37/apps/android/app/src/main/kotlin/cc/hyoban/moments/ui/BackPreview.kt) 和 [MomentsApp.kt](https://github.com/hyoban/hyoban.cc/blob/ec287f6b5d3f864c15a13cf1ede5acb2eafe0f37/apps/android/app/src/main/kotlin/cc/hyoban/moments/ui/MomentsApp.kt)。

和正文的区别：

- **整个 NavHost 在自己的 dispatcher 下。** NavHost 没有拆开的返回 API，只能整个包进 `LocalNavigationEventDispatcherOwner provides navEvents`，页面自己的 `BackHandler` 也跟着注册到这个 dispatcher 上。`BackGesture` 收下所有返回再转给它，页面的返回处理排在 Navigation 前面。所以不需要 `swipeInput`，`swipeBack` 直接调用 `start(page = true, …)`、`move`、`release`（三者改为公开）。
- **两个页面由 NavHost 标出。** 没有 `pages`，`leaving` 和 `arriving` 改为公开，在 `predictivePopEnterTransition` 里设置，晚一帧才有。
- **甩动要等 NavHost。** 页面横滑在松手的同一个事件里起动时，NavHost 还没来得及标出两个页面。`release` 要先等最多两帧再判断 `leaving == null`，否则返回会被当成「不是我们画的页面」原样转发，没有离开动画。
- **读返回栈要用受限 API。** Navigation Compose 没有公开列出整个返回栈的 API，下面用 `@SuppressLint("RestrictedApi")` 读 `currentBackStack`。

`BackGesture` 里对应的几处：

```kotlin
var leaving by mutableStateOf<String?>(null)   // 由 NavHost 的过渡设置
var arriving by mutableStateOf<String?>(null)

val handler = object : NavigationEventHandler<Info>(Info, false) {
    override fun onBackStarted(event: NavigationEvent) = start(page = false, event)
    override fun onBackProgressed(event: NavigationEvent) = move(event)
    override fun onBackCompleted() =
        if (phase == Phase.Under && !onPage) release(back = true) else input.backCompleted()
    override fun onBackCancelled() = release(back = false)
}

fun release(back: Boolean) {
    if (phase != Phase.Under) return
    running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        // 甩动可能在 NavHost 标出页面之前就松手
        repeat(2) { if (leaving == null) withFrameNanos {} }
        if (leaving == null) {
            if (back) input.backCompleted() else input.backCancelled()
            phase = Phase.Idle
            return@launch
        }
        // 之后同正文
    }
}
```

<details>
<summary>MomentsApp.kt · 接入 NavHost 与构造 swipeBack（62 行）</summary>

```kotlin
val scope = rememberCoroutineScope()
val width by rememberUpdatedState(LocalWindowInfo.current.containerSize.width.toFloat())
val density = LocalDensity.current

// NavHost 自己的 dispatcher，只接受我们的输入
val navEvents = remember {
    object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }
}
val input = remember { DirectNavigationEventInput() }
DisposableEffect(navEvents) {
    navEvents.navigationEventDispatcher.addInput(input)
    onDispose {
        navEvents.navigationEventDispatcher.removeInput(input)
        navEvents.navigationEventDispatcher.dispose()
    }
}
val gesture = remember(density) { BackGesture(scope, input, { width }, density.density) }

// 系统手势在 app 级别的 dispatcher 上接住
val appEvents = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
DisposableEffect(appEvents, gesture) {
    appEvents?.addHandler(gesture.handler)
    onDispose { gesture.handler.remove() }
}
@SuppressLint("RestrictedApi")
val backStack by navController.currentBackStack.collectAsStateWithLifecycle()
val canGoBack = backStack.count { it.destination !is NavGraph } > 1
SideEffect { gesture.handler.isBackEnabled = canGoBack }

// 构造被推入页面的横滑 Modifier：屏幕边缘（至少 24dp）留给系统手势
val edgesNow by rememberUpdatedState(WindowInsets.systemGestures)
val densityNow by rememberUpdatedState(density)
val directionNow by rememberUpdatedState(LocalLayoutDirection.current)
val canGoBackNow by rememberUpdatedState(canGoBack)
val swipeBack = remember(gesture, navController) {
    Modifier.swipeBack(
        gesture,
        edges = {
            val least = with(densityNow) { 24.dp.toPx() }
            maxOf(least, edgesNow.getLeft(densityNow, directionNow).toFloat()) to
                maxOf(least, edgesNow.getRight(densityNow, directionNow).toFloat())
        },
        canGoBack = { canGoBackNow },
    )
}

CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides navEvents) {
    NavHost(
        navController, graph,
        predictivePopEnterTransition = {
            gesture.leaving = initialState.id
            gesture.arriving = targetState.id
            BackGesture.HOLD_IN
        },
        predictivePopExitTransition = { BackGesture.HOLD_OUT },
        enterTransition = { gesture.clear(); slideInHorizontally { it } },      // 换成你原来的进入动画
        popEnterTransition = { gesture.clear(); slideInHorizontally { -it / 4 } }, // 换成你原来的返回动画
        // exitTransition、popExitTransition 保持原样
    )
}
```

</details>

每个页面最外层的 `id` 用 `NavBackStackEntry.id`：

```kotlin
Box(Modifier.fillMaxSize().backPreview(gesture, entry.id).then(if (isTabRoot) Modifier else swipeBack)) {
    content(entry)
}
```

有共享元素过渡的页面，在 `predictivePopEnterTransition` 里调用 `gesture.clear()` 并返回原来的进入过渡，**同时在 `predictivePopExitTransition` 里返回原来的退出过渡**。tab 的常驻层放在 `NavHost` 下层，NavHost 里对应的 tab destination 只做空占位和返回遮罩。

## 致谢

[Telegram](https://github.com/DrKLO/Telegram)，以及底栏参考的 [Comma](https://github.com/afk-surf/comma) 和 [FlClash](https://github.com/concord-net/FlClash)。
