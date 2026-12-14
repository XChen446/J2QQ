# 仓库约定

这个仓库正从「J2ME QQ 仿制 + Java 桥」重写成**手机端自己当 OneBot 11 应用端**。
动手前先读 [HANDOVER.md](HANDOVER.md)：目标与完成判据、硬约束、已定决策、清洗规则、待办都在那里。

## 动手前必看的两条

1. **客户端是 CLDC 1.1 子集。** 只用 `StringBuffer` / `Hashtable` / `Vector`；
   构建用 `javac -source 8 -target 8 -cp tools\stubs`（本机没有 WTK，`-bootclasspath` 也已被 JDK 25 移除）。
2. **新类必须能在 JDK 上直接跑自测再谈打包。** `-source 8` 只保证语法，不保证 API 在 CLDC 上存在；
   `test/JsonSelfTest.java` 是范本。

## 归属

- 活代码：`src/`
- 参考实现（旧客户端 UI / 桥 / 私服，待归档）：`client/`、`bridge/`、`server/`、`legacy/`
- 桩库与工具：`tools/stubs/`

改动范围与完成判据以 HANDOVER.md §7 为准；仓库没有 `.git` 时，删除前进先建基线。
