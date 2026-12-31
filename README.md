# 异环模组管理器

异环的模组管理工具，需要 Root 或 Shizuku 才能读写游戏的模组目录。

## 功能

- **已启用 / 未启用** 两个分类，分别读取游戏 `~mods` 目录和 `/storage/emulated/0/NTE mod/`
- 支持 Root 与 Shizuku 两种提权方式，设置页可查看存储、通知权限
- 导入：选择模组文件，并导入游戏模组目录
- 停用：把模组 `[模型].zip` 移到 `NTE mod`；
- 启用：解压回游戏模组目录
- 清除：删除该模组的全部文件
## 目录约定

| 用途 | 路径 |
| --- | --- |
| 模组目录 | `/storage/emulated/0/Android/data/com.hottagames.yh.laohu/files/HT/Content/PatchPaks/~mods/` |
| 停用目录 | `/storage/emulated/0/NTE mod/` |
| 模组分组与备注 | `/storage/emulated/0/NTE mod/mod_groups.json`、`mod_notes.json` |

## 构建

需要 JDK 21 与 Android SDK 37。

```bash
./gradlew :app:assembleDebug     # 调试包
./gradlew :app:assembleRelease   # 发布包，需要在 ~/.gradle/gradle.properties 配置 KEYSTORE_*
```

## 源码与许可

本项目以 **GNU General Public License v3.0** 发布，完整文本见 [LICENSE](LICENSE)。

界面与基础结构基于 [KernelSU Style UI Kit](https://github.com/chenaizhang/KernelSU-Style-UI-Kit) 修改，
修改内容见提交历史；如需分发本项目的衍生版本，请同样以 GPLv3 提供源码。

发布版本对应的源码地址：
<https://github.com/dox9999/NTE-mod-Androidmanager>

## 免责声明

使用模组后请勿跳脸官方，分享游戏截图时请给uid打码，若被封号，与管理器无任何关系，管理器仅用于管理本地模组文件，不修改游戏本体。使用 Root 或 Shizuku 存在风险，请自行评估。
