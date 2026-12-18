SET NAMES utf8mb4;
INSERT INTO template_category VALUES ('creative','创意图片',1),('life','生活记录',2),('pets','宠物写真',3);
INSERT INTO material_template VALUES
('demo-postcard','creative','旅行明信片','用一张风景照和一张旅行特写，记录你在路上的一天。','covers/demo-postcard.jpg','samples/demo-postcard.jpg',2,JSON_ARRAY('image/jpeg','image/png'),5242880,1),
('demo-poster','creative','城市海报','选择一张街景或建筑照片，感受城市的光影与色彩。','covers/demo-poster.jpg','samples/demo-poster.jpg',1,JSON_ARRAY('image/jpeg','image/png'),5242880,2),
('demo-diary','life','日常拼贴','按顺序选择三个生活片段，拼成一页私人影像日记。','covers/demo-diary.jpg','samples/demo-diary.jpg',3,JSON_ARRAY('image/jpeg','image/png'),5242880,3),
('demo-frame','life','晨光相框','选择一张 PNG 图片，在柔和的晨光里留下片刻。','covers/demo-frame.jpg','samples/demo-frame.jpg',1,JSON_ARRAY('image/png'),5242880,4),
('demo-pet','pets','萌宠写真','上传一张清晰的宠物正面照，留住它最可爱的表情。','covers/demo-pet.jpg','samples/demo-pet.jpg',1,JSON_ARRAY('image/jpeg','image/png'),5242880,5),
('demo-pair','pets','双宠合影','为两位毛茸茸的朋友各选一张照片，一起出镜。','covers/demo-pair.jpg','samples/demo-pair.jpg',2,JSON_ARRAY('image/jpeg','image/png'),5242880,6);
