# Hugo SMP Ancient Debris Miner v1.1.0 (Fabric 1.21.11 - Anti-Xray Netherrack Strip)

## Co che dao Netherrack xung quanh vuot Anti-Xray
- Server Hugo SMP bat Anti-Xray (che giau Ancient Debris sau Netherrack cho toi khi block ke ben bi dap vo).
- Mod se tu dong dao cac khoi **Netherrack / Blackstone / Basalt** xung quanh nguoi choi trong ban kinh 3.5 block (tang **Y = 13..16**) theo luoi xen ke (`STRIP_CHECKER_STEP = 2`): moi 1 khoi Netherrack vo ra se ep server cap nhat 6 khoi xung quanh no, lam lo Ancient Debris bi an.
- Tu dong ne tui dung nham xung quanh khoi sap dao (`hasAdjacentLava`).
- Ngay khi server gui goi tin cap nhat lam lo **Ancient Debris**, bot lap tuc khoa muc tieu, dao va kich hoat co che chong Ghost Block / giu do roi.

## Phim tat & Tinh nang khac
- **Phim `K`:** Bat / Tat mod (co HUD trang thai goc tren ben trai va am thanh bao hieu).
- **Auto Shop:** Tu dong mua Thuoc Khang Lua va Binh Kinh Nghiem de sua cup Mending.

## Xuat ra file `.jar`
1. **Qua GitHub Actions (Khong can cai JDK/Gradle):** Upload thu muc nay len GitHub -> tab **Actions** -> chay **Build Mod JAR** -> tai file **`hugo-debris-miner-1.1.0.jar`** trong **Artifacts**.
2. **Tren may Windows:** Cai JDK 21 + Gradle (hoac mo bang IntelliJ IDEA), chay **`build_jar.bat`**, lay file **`build/libs/hugo-debris-miner-1.1.0.jar`** bo vao `.minecraft/mods`.
