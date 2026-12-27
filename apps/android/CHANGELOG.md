# Here for Android

更新说明，最新在上，每版先中文后英文。Release notes, newest first, Chinese then English.

## 未发布

### 变化

- 编辑出行可以删除这段出行：两端只是签到、又没被别的出行用到的会一起删掉，到达的 Moment 只去掉出行信息；删除后可以撤销。
- 新出行和编辑出行选火车时，车次放在最前面；填好车次后点旁边的「时刻表」，可以看到这趟车当天的全部经停站，依次点上车站和下车站，就自动填好两端车站、计划发到时间和途经站。还没填车次时，按钮是「查车次」：像 12306 一样选出发站、到达站和日期（出发站、到达站就地输入站名、拼音或首字母，候选直接列在下面），列出当天这两站之间的车，点一趟就填好车次和上面这些。
- 保存火车行程（新出行、从截图识别、编辑行程或加一项里的班次）后，会用车次和日期向 12306 查这趟车的经停站，发到时间对得上就记下途经站，作为一项更改等你发布；连线会依次经过这些站，走这趟车真正走的线路。「发布更改」会列出途经站的变化，修改同一车次的行程时途经站会保留。

### 修复

- 火车的连线不再在车站或枢纽附近开出去再折回来，也不再因为某条线没被识别而绕一大圈（比如经芜湖的线路）；之前画好的火车连线会重新获取一次。
- 发布后马上分享照片或视频，不再重新下载刚上传的原图：手机会把它留在缓存里，一周没分享过才清掉。

---

### Changed

- A ride can be deleted from its editor: ends that are bare check-ins no other ride uses go with it, and an arrival Moment only loses the ride; the deletion can be undone.
- For a train, the ride editor now asks for its number first; 时刻表 beside it lists that train's stops for the day, and tapping where you got on and then where you got off fills in both stations, the scheduled times and the stations between. With no number yet it is 查车次: like 12306, type the two stations right in their fields (by name, pinyin or initials, the matches listed beneath) and the day to list the trains between them, and tap one to fill in its number and all of the above.
- Once a train ride is kept (新出行, 从截图识别, its editor or 加一项's 班次), the app asks 12306 for that train's stops by its number and date, and where the times match it records the stations it called at as a change to publish; its line is drawn through them, along the line it actually took. 发布更改 lists changes to them, and editing a ride keeps them while its number stays the same.

### Fixed

- Train lines no longer run out past a station or junction and come back, nor go far round where a line wasn't recognised (as through Wuhu); train lines drawn before are fetched again once.
- Sharing a photo or video after publishing it no longer downloads the original just uploaded: the phone keeps it in its cache until it has gone a week without being shared.

## 1.3.0

### 变化

- 公开的支出会把「分摊」的起止日期也发布到网站，年度回顾的用车花费按天计入所属的年份。设过分摊的公开账单会重新出现在「发布更改」里，发布一次即可。
- 所有卡片和分组列表统一成一种样子：同样的圆角、底色和边框；统计页的分类列表也和图表一样，标题写在卡片里，并写明有几个分类。
- 安装包体积减小约 46%。
- 「AI 记账」没能填好时会说明原因：连不上 AI 服务、太久没有回应、API Key 无效、余额不足、地址或模型不对、服务出错，或回答读不懂。

### 修复

- 在相册和选照片中长按或拖动时，不再误选下一行同一列的照片。
- 「AI 记账」可以用只接受默认温度的模型（如 Kimi K3），不再每次都被 AI 服务拒绝。
- 修改一笔没有账户的账单（比如从 iCost 导入的）时，不再被悄悄记到最近用的账户上；修改账单时可以选「不选账户」。
- 冷启动后时间线不再跳动：账单、步数、行程连线和「发布更改」都读好了才显示，不再一项项插进来把内容推开。

---

### Changed

- A public expense now publishes the days it is spread over, so the site's year review counts what
  the car cost in the years it is for. Public bills already spread show up in Publish changes again;
  publish them once.
- Every card and grouped list now looks the same: one corner, fill and border. The categories in
  the ledger's stats are headed inside their card like the charts, with how many there are.
- The APK is about 46% smaller.
- When AI bill can't fill the sheet it says why: the AI service can't be reached, took too long, refused
  the API key, is out of credit, has the wrong address or model, had a problem, or gave an answer that
  couldn't be read.

### Fixed

- Long-pressing or dragging in Album and the photo picker now selects the photo under your finger
  instead of the one in the row below.
- AI bill works with models that only take their own temperature, such as Kimi K3, rather than being
  refused every time.
- Changing a bill that has no account (one imported from iCost, say) no longer quietly puts it on the
  account last paid from; a bill being changed can be set to No account.
- The timeline no longer jumps after a cold start: it shows once the bills, steps, ways between
  stops and Publish changes are all read, rather than each pushing the rows aside as it came.

## 1.2.0

### 新增

- 支出可以设「分摊」：车险摊到一年，车款摊到十年，或者一直摊到今天（「至今」），记账统计按天平均算进它管的每一天，提前续保也不会让一年里出现两次车险；
  账单、账户余额和资产仍是付款当天的全额。摊到今天的（车款）在「全部账本」的统计里默认不计入，点「计入至今分摊」可以算进来；单个账本默认计入。

### 变化

- 记账统计按年和全部时显示月均支出（只算过完的月份），「每月」图上有月均线；每个分类写出比上月或去年同期多花少花了多少。
- 记账统计的「累计」图改叫「累计支出」或「累计收入」，写明截至哪天，今年（本月）和去年（上月）同期的金额各自标在图例上。
- 记账统计的「收支对比」只在有结余时显示结余率，支出超过收入时改为写出两者的金额。
- 时间线改成最新的在顶部，打开就停在顶上的今天，一天之内也从晚到早；想要原来的样子，在「我」的「时间线方向」里选最新的在底部。
- 苏州的地铁出行沿轨道画出来，换乘也算在内，不再是一条直线；起点或终点离地铁站超过 1.5 公里，
  或者不在苏州的线网里，还是直线。
- 选了地点、加了美食或花费就能保存，不用再补文字或照片。
- 美食和花费没填金额时，时间线的气泡里也显示菜名（或花在哪）和评价。
- 旅程和出行的路线画得更细，放大到街道也贴着路走；沿足迹画的旅程也一样。
- 地图上的地点挨得更近才会叠成一堆，离得远的不再被并进去。
- 美食和花费的金额、人均都精确到分，分享文案里的人均也不再取整到元。
- 底部标签栏最后一格会记住上次选的页面（比如账本），重新打开 App 后还是它，不再回到「我」。
- 页面上滑后，标题栏后面不再透出滚过去的内容，标题和副标题更好读。
- 启动、滚动、切换标签页和地图都更快，占用的内存也更少。

### 修复

- 记账统计里点「未分类」只列出没有分类的账单，不再是这段时间的全部；手续费和优惠也能点开。
- 与上月、去年同期比较时不再漏掉月底几天；日均从第一笔账单算起，不算今天以后的账单；去年没从 1 月记起时不再和它比较。

### 需要留意

- 账本与步数数据库新增了查询索引（账本还有分摊的字段）并升级版本号，装过本版本后不能直接降级回旧版 APK。

---

### Added

- An expense can be spread over the days it is for, such as a year's insurance or a car over ten, or
  every day up to today: the ledger's statistics count it evenly on each of them, so renewing early
  no longer puts two premiums in one year. Bills, balances and assets keep it whole on the day it
  was paid. What is spread up to today, such as the car, stays out of All books' statistics until you
  tap Count what is spread to today; a single book counts it from the start.

### Changed

- The ledger's statistics show what an average month came to over a year or all time, counting only the
  months that are over, with a line for it on the By month chart; each category says how much more
  or less it is than by this time last month or year.
- The statistics' Running total chart is now Total spent or Total earned: it says up to which day, and
  the legend gives what this year or month and the one before had each come to by then.
- The statistics' Income and expenses chart gives a savings rate only when something was left; when more
  was spent than earned, it gives the two amounts instead.
- The timeline now has its newest at the top: it opens at today, each day from its latest to its
  earliest. For the way it was, choose Newest at the bottom under Timeline direction in Me.
- A metro ride in Suzhou is drawn along its tracks, changes of line included, rather than as
  a straight line; one that starts or ends over 1.5 km from a station, or outside Suzhou's
  network, stays straight.
- A meal or a cost at a place can be saved without adding words or a photo.
- A meal or a cost without an amount still shows what it was and its verdict in the timeline's
  bubbles.
- Trips' and rides' routes are drawn finer, keeping to the road zoomed in to a street; so are
  trips drawn along footprints.
- Places on the map gather into a stack only when closer together, so one standing well apart is no
  longer taken into it.
- What a meal or a cost came to and each one's share are shown to the cent, the share no longer
  rounded to the yuan in what is shared.
- The tab bar's last slot remembers the page you last chose there, such as the ledger, when the app
  is opened again, rather than going back to Me.
- What scrolls up under a page's title bar no longer shows through it, so its title and subtitle
  read clearly.
- Starting the app, scrolling, switching tabs and the map are faster, and it uses less memory.

### Fixed

- Tapping Uncategorized in the ledger's statistics lists only the bills without a category, not every
  bill of the time; fees and discounts open too.
- Comparisons with last month or year no longer miss a month's last days, and the daily average
  counts from the first bill and leaves out bills dated after today. A last year the ledger began
  after its January is no longer compared with.

### Mind

- The ledger and steps databases add query indexes (the ledger also the days an expense is spread
  over) and bump their schema versions, so installing this version cannot be downgraded directly to an older APK.

## 1.1.0

### 新增

- **步数**：新的记录项。从 Health Connect 读每天的步数，显示在时间线、当天页面和旅程每一天的
  最后一行。步数只留在手机上，只进你自己的 WebDAV 备份。
- 足迹和旅程里判断一段路是不是步行时会参考步数：走路或跑步不再因为系统还停在「乘车」「骑行」
  而被认错。

### 修复

- 打码又能认出人脸和车牌了：1.0.0 里它总是说「现在认不了人脸和车牌」。

### 需要留意

- 步数要在 我 → 步数 里允许 Here 读取，并且手机的健康 App 要把步数写进 Health Connect（在
  Health Connect 里允许它写入）。能读到多早取决于健康 App 写进去了多少。

---

### Added

- **Steps**: a new item. Each day's steps are read from Health Connect and shown as the last
  line of the day on the timeline, on the day's page and in a trip's days. Steps stay on the
  phone and go only into your own WebDAV backup.
- Footprints and trips use the steps to tell whether a stretch was walked: a walk or a run is
  no longer mistaken for a drive or a ride because the system still said so.

### Fixed

- Covering faces and plates finds them again: in 1.0.0 it always said it couldn't.

### Mind

- Allow Here to read steps in Me → Steps, and let your phone's health app write steps to
  Health Connect (allow it there). How far back they go depends on what the health app wrote.

## 1.0.0

Here 的第一个正式版本。

Here 把生活记在手机上：写下的时刻、去过的地方、走过的旅程，还有只留在手机里的账本和足迹。
接上自己的站点后，改动经你过目再一次发布；不接也能单独用。

需要 Android 13 或更高版本的 arm64 手机。

- **时间线、地图、相册**：时刻和打卡按时间读，地点和旅程在地图上看，旅程可以回放。相册把手机
  图库、NAS 和相机里的照片放在一起。
- **写**：一条时刻可以有文字、最多九张照片或视频、时间、地点和花费；只有地点就是一次打卡。时间
  和地点取自第一张照片。新选的照片默认给人脸和车牌打码，在手机上完成。
- **地图**：地点按第一次去的年份着色，可以按时间筛选，也可以关掉地点照片只看气泡。路线沿公路
  和铁路画，航班沿大圆航线。
- **旅程与计划**：从离家和回家的打卡里发现可能的旅程；计划中的旅程只出现在地图和旅程页；
  可以和你自己配置的 AI 服务一起规划。
- **出行**：乘车、航班、地铁、轮渡记作「怎么到这儿的」，每一程是一张登机牌，也可以从出行 App
  的截图里识别过去的航班和火车。
- **账本**：多账本、多币种、账户、分类和退款，支持导入 iCost 的备份和导出；侧键或控制中心的
  「AI 记账」读当前页面记一笔。账单默认私有。
- **足迹**：在手机上记录 GPS 轨迹，永不发布。可导入 GPX 和一生足迹的 CSV。
- **东西、纪念日**：设备与订阅、按公历或农历重复的日子。不用的模块可以在「记录项」里关掉，
  数据保留。
- **发布**：所有改动先留在手机上，「发布更改」逐项列出与站点的差异，「全部发布」一次送出。上传的
  原图会抹掉拍摄位置。
- **分享**：把文字和照片交给别的 App 的编辑框，从不替你发送。
- **小组件**：那年今天、旅程、热力图。
- **备份与更新**：账本、足迹和记录可备份到你自己的 WebDAV 目录并从中恢复；更新来自这个仓库的
  GitHub Releases，安装前校验签名。
- **隐私**：构建里没有密钥，也没有默认的站点。记录只在你点「全部发布」时离开手机；账本和足迹
  除了你自己的 WebDAV 备份哪儿也不去。

### 需要留意

- 账本和足迹只存在手机上，卸载即丢失。请在 我 → 备份 里设好备份。
- 侧键只支持特定机型，相机只支持 Sony α7C II（Android 16 及以上）。

---

The first stable release of Here.

Here keeps your life on your phone: the Moments you write, the places you have been, the trips
you took, and a ledger and GPS footprints that never leave it. Connect your own site and your
changes are published together once you have reviewed them; without one, Here works on its own.

It needs an arm64 phone running Android 13 or later.

- **Timeline, Map, Album**: read Moments and check-ins by time, see places and trips on the map,
  and play a trip back. Album brings together photos from the phone's gallery, a NAS and a camera.
- **Writing**: a Moment holds text, up to nine photos or videos, a time, a place and a cost; a
  place alone is a check-in. Time and place come from the first photo. Faces and licence plates
  in newly picked photos are covered by default, on the phone.
- **Map**: places are coloured by the year you first went, can be narrowed to a time, and can be
  drawn as balloons with Place photos off. Routes follow roads and railways; flights follow
  their great circle.
- **Trips and plans**: possible trips are found from check-ins leaving and returning home. A
  planned trip shows only on the map and trip pages, and can be planned with the AI service you
  set up.
- **Transit**: a train, flight, metro or ferry is recorded as how you got somewhere. Each ride
  is a boarding pass, and past flights and trains can be read from a travel app's screenshots.
- **Ledger**: several books and currencies, accounts, categories and refunds, importing iCost
  backups and exports. AI bill, from the side key or a quick settings tile, reads the page in
  front and records it. Bills are private by default.
- **Footprints**: GPS tracks recorded on the phone and never published. GPX and 一生足迹 CSV
  files can be imported.
- **Things and Occasions**: devices and subscriptions, and days that recur by the Gregorian or
  lunar calendar. Turn off the modules you don't use in Items; their data stays.
- **Publishing**: every change stays on the phone until you publish. Publish changes lists each
  one against the site's copy, and Publish all sends them together. Uploaded originals have
  their location removed.
- **Sharing**: text and photos are handed to another app's composer. Here never posts for you.
- **Widgets**: On this day, Trips and Heatmap.
- **Backup and updates**: the ledger, footprints and records back up to your own WebDAV
  directory and restore from it. Updates come from this repository's GitHub Releases, and the
  signature is checked before installing.
- **Privacy**: the build holds no keys and no default site. Records leave the phone only when
  you tap Publish all; the ledger and footprints go nowhere but your own WebDAV backup.

### Mind

- The ledger and footprints exist only on the phone, and uninstalling loses them. Set up a
  backup in Me → Backup.
- The side key works on one phone model only, and the camera only with a Sony α7C II (Android 16
  or later).
