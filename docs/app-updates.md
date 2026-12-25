
### Gitee 本机自动同步

GitHub Release 仍是唯一正式发布入口。GitHub Actions 默认只验签、核对正式 APK 并准备更新清单；云端上传 Gitee 需显式选择手动运行的 `try_cloud_mirror`（保留排障选项）。本机定时执行 `tools/mirror-watch.py --credential-file <私有令牌RTF路径> --state-dir <本机状态目录>`，仅发现新稳定版本或镜像缺失时调用已验证的本机同步流程。禁止把私人令牌加入仓库；同一个版本已同步时只读取检查，不重复上传。Gitee 原始更新清单必须等公开下载验证成功才视为同步完成；其镜像及缓存可能延迟数分钟。Mac 关机、睡眠或离线期间 GitHub 仍正常提供更新，Gitee 补同步在 Mac 恢复在线后进行。
