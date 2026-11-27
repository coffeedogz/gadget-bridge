/*  Copyright (C) 2026 sbutnari

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

/**
 * The watch faces built into the W301GB firmware (ids, names, number of styles, widget settings). The faces are drawn
 * by the watch; Gadgetbridge builds the packages that register them (see OnePlusWatchfaceCatalog).
 *
 * - [editions]: SKU prefixes (first 6 digits of the 13.1 SKU) that offer the face; null = every edition
 *   (010100 Cobalt, 010101 / 010102 standard, 010103 Cyberpunk, 010104 Harry Potter).
 * - [minRom]: the minimum firmware version code; older firmware fails the install (13.17 result 4).
 * - [widgets]: widget_count, current_widget, current_widget1..3, image_count of the config, when not all 0.
 */
object OnePlusWatchfaceTable {
    const val MODEL = "W301GB"
    /** The built-in photo (album) face: in every firmware, added back without a package. */
    const val PHOTO_FACE = 65534

    class Face(
        val number: Int,
        val nameEn: String,
        val nameCn: String,
        val nameHw: String,
        val nameTw: String,
        val styles: Int,
        val category: String,
        val minRom: Int,
        val editions: Set<String>?,
        val widgets: IntArray = IntArray(6),
    ) {
        val key get() = "%s_%05d".format(MODEL, number)
    }

    val FACES: List<Face> = listOf(
        Face(1, "Hand", "指针", "指針", "指針", 1, "classic", 0, null),
        Face(2, "Rome", "罗马", "羅馬", "羅馬", 1, "classic", 0, null),
        Face(3, "Time", "时光", "時光", "時光", 1, "interest", 0, null),
        Face(4, "Gradient", "渐变", "漸變", "漸變", 6, "interest", 0, null),
        Face(5, "Daily activity", "每日活动", "每日活動", "每日活動", 1, "sports", 0, null),
        Face(6, "Red velvet", "红绒", "紅絨", "紅絨", 1, "dynamic", 0, null, widgets = intArrayOf(0, 0, 0, 0, 0, 7)),
        Face(7, "Texture", "质感", "質感", "質感", 1, "classic", 0, null),
        Face(8, "Symmetry", "对称", "對稱", "對稱", 1, "sports", 0, null),
        Face(9, "Ring", "圆环", "圓環", "圓環", 1, "sports", 0, null),
        Face(10, "Foldover", "叠影", "疊影", "疊影", 1, "dynamic", 0, null),
        Face(11, "Silver wire", "银线", "銀線", "銀線", 1, "concise", 0, null),
        Face(12, "Practical", "实用", "實用", "實用", 1, "functional", 0, null, widgets = intArrayOf(4, 2, 1, 11, 7, 0)),
        Face(13, "Big words", "大文字", "大文字", "大文字", 1, "functional", 0, null, widgets = intArrayOf(3, 2, 1, 7, 0, 0)),
        Face(14, "Sport", "运动", "運動", "運動", 1, "sports", 0, null),
        Face(15, "Inside collect", "内敛", "內斂", "內斂", 1, "functional", 0, null),
        Face(16, "Hip Hop", "嘻哈", "嘻哈", "嘻哈", 1, "interest", 300300, null),
        Face(17, "90s pop", "彩球数字", "彩球數字", "彩球數字", 1, "dynamic", 300300, null),
        Face(18, "Brushed type", "多纹数字", "多紋數字", "多紋數字", 1, "dynamic", 300300, null),
        Face(19, "Kinetic cycle", "活力圆环", "活力圓環", "活力圓環", 1, "concise", 300300, null),
        Face(20, "Red gear", "红色涡轮", "紅色渦輪", "紅色渦輪", 1, "classic", 300300, null),
        Face(21, "Dreaming blue", "蓝色幻想", "藍色幻想", "藍色幻想", 1, "concise", 300300, null),
        Face(22, "Rainbow tracker", "彩虹运动", "彩虹運動", "彩虹運動", 1, "sports", 300300, null),
        Face(23, "Quadratic", "指针圆环", "指針圓環", "指針圓環", 1, "sports", 300300, null),
        Face(24, "Workout numbers", "运动数字", "運動數字", "運動數字", 1, "sports", 300300, null),
        Face(25, "Triple ring tracker", "运动三环", "運動三環", "運動三環", 1, "functional", 300300, null),
        Face(26, "Symmetric tracker", "对称运动", "對稱運動", "對稱運動", 1, "functional", 300300, null, widgets = intArrayOf(1, 1, 0, 0, 0, 0)),
        Face(28, "Retro electronics", "运动液晶", "運動液晶", "運動電漿", 1, "classic", 300300, null),
        Face(29, "Kinetic tracker", "活力运动", "活力運動", "活力運動", 4, "dynamic", 300300, null, widgets = intArrayOf(1, 12, 0, 0, 0, 0)),
        Face(30, "Geometric", "几何解构", "幾何解構", "幾何解構", 4, "interest", 300300, null, widgets = intArrayOf(1, 12, 0, 0, 0, 0)),
        Face(31, "Bumblebee", "大黄蜂", "大黃蜂", "大黃蜂", 4, "classic", 300300, null),
        Face(32, "Classic LCD", "经典液晶", "經典液晶", "經典電漿", 1, "classic", 300300, null),
        Face(33, "Metropolitan", "大都会", "大都會", "大都會", 1, "dynamic", 300300, null),
        Face(34, "Mech tracker", "金属机甲", "金屬機甲", "金屬機甲", 1, "classic", 300300, null),
        Face(35, "Stellar", "星空盘", "星空盤", "星空盤", 1, "interest", 300300, null),
        Face(36, "Neon", "多彩线条", "多彩線條", "多彩線條", 1, "dynamic", 300300, null),
        Face(37, "Kinetic tracker", "活力双环", "活力雙環", "活力雙環", 3, "classic", 300300, null),
        Face(38, "Gear tracker", "运动齿轮", "運動齒輪", "運動齒輪", 1, "classic", 300300, null),
        Face(39, "Gearhead", "金属幻想", "金屬幻想", "金屬幻想", 1, "classic", 300300, null),
        Face(40, "Sunset glow", "一抹霞光", "一抹霞光", "一抹霞光", 1, "concise", 300300, null),
        Face(41, "Retro rings", "复古圆环", "復古圓環", "復古圓環", 1, "concise", 300300, null),
        Face(42, "Retro firework", "复古烟火", "復古煙火", "復古煙火", 1, "concise", 300300, null),
        Face(43, "Retro wave", "复古波点", "復古波點", "復古波點", 1, "concise", 300300, null),
        Face(44, "Retro twill", "复古斜纹", "復古斜紋", "復古斜紋", 1, "concise", 300300, null),
        Face(45, "Interplanetary", "互动星球", "互動星球", "互動星球", 1, "interest", 300300, null),
        Face(46, "Afterglow", "每日光影", "每日光影", "每日光影", 1, "interest", 300300, null),
        Face(47, "Laser light", "经典雷射", "經典鐳射", "經典鐳射", 1, "classic", 300300, null),
        Face(48, "Time loop", "时间回廊", "時間回廊", "時間回廊", 1, "concise", 300300, null),
        Face(49, "Atomic", "原子世界", "原子世界", "原子世界", 1, "concise", 300300, null),
        Face(50, "Orbital", "太阳系", "太陽系", "太陽系", 2, "interest", 300300, null),
        Face(51, "Wanzai", "大眼万仔", "大眼萬仔", "大眼萬仔", 1, "interest", 300300, null),
        Face(54, "Lunar Eclipse", "月食", "月食", "月食", 2, "concise", 650654, null),
        Face(55, "Daily Exercise", "每日运动", "每日運動", "每日運動", 4, "sports", 650654, null),
        Face(56, "Cosmic Spiral", "螺旋曲线", "螺旋曲線", "螺旋曲線", 1, "dynamic", 650654, null),
        Face(57, "Punk Wanzai", "朋克万仔", "朋克萬仔", "朋克萬仔", 1, "interest", 650654, null),
        Face(65518, "Moon shadow", "月影", "月影", "月影", 1, "cobalt", 0, setOf("010100")),
        Face(65519, "Chrome green", "铬绿", "鉻綠", "鉻綠", 1, "cobalt", 0, setOf("010100")),
        Face(65520, "Chill night", "冷冽", "冷冽", "冷冽", 1, "cobalt", 0, setOf("010100")),
        Face(65521, "Domino", "白浅", "白淺", "白淺", 1, "cobalt", 0, setOf("010100")),
        Face(65522, "Eagle", "鹰", "鷹", "鷹", 1, "harry_potter", 0, setOf("010104")),
        Face(65523, "Lion", "狮子", "獅子", "獅子", 1, "harry_potter", 0, setOf("010104")),
        Face(65524, "Snake", "蛇", "蛇", "蛇", 1, "harry_potter", 0, setOf("010104")),
        Face(65525, "Badger", "獾", "獾", "獾", 1, "harry_potter", 0, setOf("010104")),
        Face(65526, "Castle", "城堡", "城堡", "城堡", 1, "harry_potter", 0, setOf("010104")),
        Face(65527, "Hogwarts School", "霍格沃兹学院", "霍格沃茲學院", "霍格沃茲學院", 1, "harry_potter", 0, setOf("010104")),
        Face(65528, "Dazzle light", "炫光", "炫光", "炫光", 1, "cyberpunk", 0, setOf("010103")),
        Face(65529, "Yellowstone", "黄石", "黃石", "黃石", 1, "cyberpunk", 0, setOf("010103")),
        Face(65530, "Micro parts", "微件", "微件", "微件", 1, "cyberpunk", 0, setOf("010103")),
        Face(65531, "Latosolic red", "赤红", "赤紅", "赤紅", 1, "cyberpunk", 0, setOf("010103")),
        Face(65532, "Loop", "回路", "迴路", "迴路", 1, "cyberpunk", 0, setOf("010103")),
    )

    /** The faces offered for a watch edition (its SKU, e.g. "01010101"); all common faces if the SKU is unknown. */
    fun forSku(sku: String?): List<Face> {
        val edition = sku?.take(6)
        return FACES.filter { it.editions == null || (edition != null && edition in it.editions) }
    }
}
