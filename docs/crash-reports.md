# 崩溃报告

崩溃后，下次打开设置会弹窗显示报告，可以复制，也可以用浏览器发到 GitHub issue。键盘再次弹出时，候选栏也会提示一次。最近 5 份留在“调试记录”页，可以导出。代码在 `app/src/main/kotlin/…/Crash.kt`。

不会自动上传。GitHub 只是打开填好的新建 issue 页面，由用户自己提交；太长时省去中间的调用位置。

## 记什么

- 版本、系统、手机型号、时间（UTC）、启动后过了多久、哪个线程。
- 界面和服务的崩溃：异常的类名和调用位置。
- 引擎和其他原生代码的崩溃：信号、出错线程的调用位置，以及引擎源码里的位置（`engine-errors.txt`，由 [Ayano](https://github.com/KiriKira/ayano) 的 `host.rs` 写下）。这些在应用下次启动时向系统查询，Android 10 查不到，Android 11 上没有调用位置。

## 不记什么

issue 是公开的，报告里不能有用户输入的内容：

- 异常信息可能引用原文，比如 `For input string: "…"`。只有确定不会引用的几类才保留，其余写成 `…`，见 `Crash.said`。新加异常类型前先想一想它的信息里会不会带文字。
- 引擎出错时的信息也可能引用原文，所以只记位置。
- 系统给的原生崩溃记录里有内存、日志和出错信息，只读信号和调用位置，见 `Tombstone`。

## 还原位置

正式版的类名和方法名是缩短过的，发布页的 `typemore-版本-mapping.txt.gz` 用来还原。测试包的在同一次 Actions 运行的产物 `mapping` 里。

```bash
gunzip -k typemore-0.3.2-mapping.txt.gz
```

```bash
java -cp r8lib.jar com.android.tools.r8.retrace.Retrace typemore-0.3.2-mapping.txt 报告.txt
```

`r8lib.jar` 在 `https://storage.googleapis.com/r8-releases/raw/8.12.14/r8lib.jar`，也可以用 Android SDK 里的 `retrace`。
