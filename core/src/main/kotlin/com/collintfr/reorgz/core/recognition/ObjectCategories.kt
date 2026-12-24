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
