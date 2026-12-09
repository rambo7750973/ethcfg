# 配置档案格式

档案用于保存常用的一套 IPv4 配置（例如「办公室」「家里」），一键应用到当前选中的有线网卡。

## 存储位置

- 使用 AndroidX DataStore Preferences，文件名 `ethcfg`。
- 全部档案序列化为一段 JSON，存放在 key `profiles_json` 下。
- 首选通道存放在同一个文件的 key `preferred_channel_id` 下。

## 单条档案字段

```json
{
  "id": "0f8d7b1e-4a3c-4f8e-9c2a-1b2c3d4e5f60",
  "name": "办公室",
  "address": "192.168.1.50",
  "prefixLength": 24,
  "gateway": "192.168.1.1",
  "dns": ["223.5.5.5", "1.1.1.1"]
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | string | 应用生成的 UUID，用于增删改定位 |
| `name` | string | 用户可读名称；重名时自动追加 ` (2)`、` (3)` |
| `address` | string | 点分十进制 IPv4 |
| `prefixLength` | int | 0–32 |
| `gateway` | string | 可为空字符串，表示不设置网关 |
| `dns` | string[] | 可为空数组 |

## 兼容与迁移

- 解码使用 `ignoreUnknownKeys = true`，新增字段不会让旧档案读取失败。
- 解码失败（例如手工改坏了 JSON）时返回空列表，不会崩溃；界面表现为「还没有档案」。
- 当前版本为第 1 版格式，尚未发生字段重命名；若以后需要迁移，在 `ProfileCodec` 里先按旧结构解析、再转换到新结构，并保留同样的容错语义。
- 档案与「接口当前已生效的配置」完全解耦：删除档案不会回滚已经写入系统的地址。

## 测试固化

`app/src/test/java/com/ethcfg/app/data/ProfileTest.kt` 会：

- 编码后解码，断言内容完全一致（往返解析）；
- 断言损坏的 JSON 解码为空列表而不是抛异常；
- 断言重名追加序号、编辑自身不触发重名、空名回退到「未命名配置」。
