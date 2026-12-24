// Copied from QRAlarm (GPLv3), https://github.com/sweakpl/qralarm-android, and its fork by collintfr.
package com.collintfr.reorgz.core.recognition

/** Canonical names from the bundled EfficientDet-Lite0 COCO label map. Never persist UI text. */
object ObjectCategories {
    val ids: List<String> = listOf(
        "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat",
        "traffic light", "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat",
        "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack",
        "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball",
        "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket",
        "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple",
        "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake",
        "chair", "couch", "potted plant", "bed", "dining table", "toilet", "tv", "laptop",
        "mouse", "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink",
        "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush"
    ).sorted()

    /** Everyday names for the same things. */
    private val OTHER_NAMES = mapOf(
        "mug" to "cup", "coffee mug" to "cup", "coffee cup" to "cup", "glass" to "wine glass", "phone" to "cell phone", "mobile phone" to "cell phone", "smartphone" to "cell phone",
        "fridge" to "refrigerator", "television" to "tv", "plant" to "potted plant", "houseplant" to "potted plant", "flower pot" to "potted plant", "sofa" to "couch",
        "hair dryer" to "hair drier", "hairdryer" to "hair drier", "blow dryer" to "hair drier", "table" to "dining table", "computer" to "laptop", "remote control" to "remote",
        "computer mouse" to "mouse", "bike" to "bicycle", "motorbike" to "motorcycle", "plane" to "airplane", "ball" to "sports ball", "purse" to "handbag", "bag" to "handbag",
        "doughnut" to "donut", "teddy" to "teddy bear", "stuffed animal" to "teddy bear", "faucet" to "sink", "tap" to "sink", "stove" to "oven", "water bottle" to "bottle",
        "rucksack" to "backpack", "tooth brush" to "toothbrush",
    )

    /** Where each thing is, or what kind of thing it is. A person asks for "something in the kitchen". */
    private val KINDS = mapOf(
        "kitchen food drink cooking" to "bottle, wine glass, cup, fork, knife, spoon, bowl, microwave, oven, toaster, sink, refrigerator, dining table",
        "food fruit vegetable snack kitchen eat" to "banana, apple, sandwich, orange, broccoli, carrot, hot dog, pizza, donut, cake",
        "bathroom" to "toilet, sink, hair drier, toothbrush, scissors",
        "bedroom" to "bed, clock, book, teddy bear, tie, chair, cell phone",
        "living room lounge" to "couch, chair, tv, remote, potted plant, vase, book, clock",
        "furniture" to "bench, chair, couch, bed, dining table",
        "office desk electronics device work" to "laptop, mouse, keyboard, cell phone, tv, remote",
        "office desk stationery school" to "book, scissors, clock, chair",
        "bag luggage travel hallway" to "backpack, handbag, suitcase, umbrella",
        "clothes clothing wear" to "tie, handbag, backpack",
        "animal pet" to "bird, cat, dog, horse, sheep, cow, elephant, bear, zebra, giraffe",
        "sport sports exercise game toy" to "frisbee, skis, snowboard, sports ball, kite, baseball bat, baseball glove, skateboard, surfboard, tennis racket, bicycle",
        "vehicle transport street outside outdoors" to "bicycle, car, motorcycle, airplane, bus, train, truck, boat",
        "street outside outdoors garden" to "traffic light, fire hydrant, stop sign, parking meter, bench, potted plant, bird, dog, cat",
        "child toy" to "teddy bear, kite, frisbee, sports ball",
    ).entries.flatMap { (words, things) -> things.split(", ").map { it to words.split(' ') } }.groupBy({ it.first }, { it.second }).mapValues { it.value.flatten().toSet() }

    /** Every thing that fits a word in [text], the closest first. The words can be names, everyday names, places or kinds. */
    fun search(text: String): List<String> {
        val words = Regex("""[\p{L}\p{N}]+""").findAll(text.lowercase()).map { it.value }.filter { it.length > 1 }.flatMap { listOf(it, it.removeSuffix("s"), it.removeSuffix("es")) }.toSet()
        // "living room" and "coffee mug" are two words, so compare the whole text too.
        val whole = " " + words.joinToString(" ") + " "
        fun score(id: String): Int {
            val names = listOf(id) + OTHER_NAMES.filterValues { it == id }.keys
            return when {
                find(text) == id -> 4
                names.any { n -> n in words || " $n " in whole || " $n " in " ${text.lowercase()} " } -> 3
                names.any { n -> n.split(' ').any { it in words } } -> 2
                KINDS[id].orEmpty().any { it in words } -> 1
                else -> 0
            }
        }
        return ids.map { it to score(it) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
    }

    /** Finds a thing by its name or by an everyday name for it, such as "fridge" or "Bananas". */
    fun find(name: String): String? {
        val word = name.trim().lowercase().replace('_', ' ').replace('-', ' ').removePrefix("a ").removePrefix("an ").removePrefix("my ").removePrefix("the ")
        return listOf(word, word.removeSuffix("s"), word.removeSuffix("es")).firstNotNullOfOrNull { w -> w.takeIf { it in ids } ?: OTHER_NAMES[w] }
    }

    fun displayName(id: String): String = id.replaceFirstChar { it.uppercaseChar() }

    fun isValid(method: String, categoryId: String?, customObjectCount: Int = 0): Boolean =
        method in setOf("NONE", "CODE", "OBJECT", "CUSTOM_OBJECT") &&
            (method != "OBJECT" || categoryId in ids) &&
            (method != "CUSTOM_OBJECT" || customObjectCount > 0)
}
