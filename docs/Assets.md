# 示例图片来源

[模板库](../Requirements.md)中的六套图片取自 Unsplash，下载时由图片服务输出两档尺寸。使用范围为本项目的模板封面、测试样图和演示上传文件。原图和授权说明见各条链接及 [Unsplash License](https://unsplash.com/license)。

| 模板 ID | 图片原始地址 | 其他复用 |
| --- | --- | --- |
| demo-postcard | [Unsplash 1476514525535-07fb3b4ae5f1](https://images.unsplash.com/photo-1476514525535-07fb3b4ae5f1) | postcard.jpg |
| demo-poster | [Unsplash 1540959733332-eab4deabeeaf](https://images.unsplash.com/photo-1540959733332-eab4deabeeaf) | 无 |
| demo-diary | [Unsplash 1495474472287-4d71bcdd2085](https://images.unsplash.com/photo-1495474472287-4d71bcdd2085) | 无 |
| demo-frame | [Unsplash 1490750967868-88aa4486c946](https://images.unsplash.com/photo-1490750967868-88aa4486c946) | flower.png |
| demo-pet | [Unsplash 1552053831-71594a27632d](https://images.unsplash.com/photo-1552053831-71594a27632d) | pet.jpg |
| demo-pair | [Unsplash 1548199973-03cce0bbc87b](https://images.unsplash.com/photo-1548199973-03cce0bbc87b) | 无 |

图片随源码放在 `backend/src/main/resources/demo/`。covers 为 800 × 1000 JPEG，samples 为 1200 × 1500 JPEG。文件命名为模板 ID 加 .jpg。两个示例 JPEG 来自对应封面，flower.png 为同一花卉来源输出的 PNG。演示上传样例放在 [examples/uploads](../examples/uploads)。Java 按用户上传图合成成品，包内样图保留用于测试，运行时不访问第三方图片站点。
