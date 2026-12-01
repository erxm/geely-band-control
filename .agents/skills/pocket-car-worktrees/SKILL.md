---
name: pocket-car-worktrees
description: 在口袋车控多个 Git 工作树间核对提交与未提交源码，追查漏带的手机或穿戴改动，判断用户指定的分支清理候选。
---

# 核对多工作树改动

用户问「穿戴那部分也合了吗」时，先确认要比对的主干、标签或试装提交。查远端主干时先核对 `git ls-remote origin refs/heads/main` 与本地 `origin/main` 的 SHA。必要时更新远端跟踪引用，再对同一个提交作比较。

从仓库根运行下面的只读清点。参数可以是本地已存在的引用或提交，默认是 `origin/main`。脚本返回基准 SHA、各工作树路径、分支、HEAD、领先和落后提交数。工作区改动以文件名和 Git 状态呈现。

```powershell
$report = node ./.agents/skills/pocket-car-worktrees/scripts/show-worktrees.mjs origin/main | ConvertFrom-Json
$report.worktrees | Where-Object { $_.ahead -gt 0 -or $_.changes.Count -gt 0 -or $_.error } |
    Select-Object path, branch, ahead, behind, changes, error
```

- `ahead = 0` 表示该工作树的 HEAD 已包含在基准提交的历史中。仍要看 `changes` 的两列状态，分别对应暂存区和工作区，`??` 表示未跟踪文件。有错误的记录需要单独核实。
- 追查某项修复时，按用户描述定位相关端的文件。用 `git -C <工作树> diff`、`git -C <工作树> diff --cached` 与基准中的实现核对。遇到 squash、cherry-pick 或后续回退时，按补丁与现行源码确认功能。不同提交 SHA 本身不能证明漏合。
- 若用户明确要求清理，操作前重新检查候选的工作区状态、锁定标志，以及 Git 忽略的试装包、签名和本机配置的去向。清点结果提供候选与原因，实际清理范围由该次请求决定。
