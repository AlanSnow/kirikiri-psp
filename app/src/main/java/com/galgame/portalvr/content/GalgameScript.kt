package com.galgame.portalvr.content

enum class SceneMood(val label: String, val assetPath: String) {
    SUNSET("黄昏教室", "galgame/bg_classroom_sunset.png"),
    TWILIGHT("暮夜教室", "galgame/bg_classroom_twilight.png"),
}

enum class CharExpression(val label: String, val assetPath: String) {
    SMILE("微笑", "galgame/char_smile.png"),
    BLUSH("害羞", "galgame/char_blush.png"),
}

enum class DepthPreset(
    val label: String,
    val charZ: Float,
    val bgZ: Float,
    val charScale: Float,
    val allowCrossing: Boolean,
) {
    STANDARD("标准景深", charZ = -0.28f, bgZ = -1.65f, charScale = 1.00f, allowCrossing = false),
    DEEP("强视差", charZ = -0.18f, bgZ = -2.25f, charScale = 0.94f, allowCrossing = false),
    POP_OUT("破框靠近", charZ = 0.06f, bgZ = -1.85f, charScale = 0.88f, allowCrossing = true),
}

data class DialogueLine(
    val speaker: String,
    val text: String,
    val mood: SceneMood,
    val expression: CharExpression,
    val charOffsetX: Float = 0.0f,
    val suggestedDepth: DepthPreset? = null,
)

object GalgameScript {
    val lines = listOf(
        DialogueLine(
            speaker = "星野 凛",
            text = "呀，放学后你还留在这里呀？试着左右稍微歪一下头看看——透过这扇窗，能看到我身后的整间教室哦。",
            mood = SceneMood.SUNSET,
            expression = CharExpression.SMILE,
            charOffsetX = 0.0f,
        ),
        DialogueLine(
            speaker = "星野 凛",
            text = "夕阳照在课桌上的光线好温柔……连窗外的樱花瓣都飘进教室里了。是不是感觉不再是一张平面的画面了？",
            mood = SceneMood.SUNSET,
            expression = CharExpression.SMILE,
            charOffsetX = 0.06f,
        ),
        DialogueLine(
            speaker = "星野 凛",
            text = "诶……你、你靠窗框那么近干嘛啦！就算这是空间传送门，被这样盯着看也是会不好意思的……",
            mood = SceneMood.SUNSET,
            expression = CharExpression.BLUSH,
            charOffsetX = 0.0f,
            suggestedDepth = DepthPreset.POP_OUT,
        ),
        DialogueLine(
            speaker = "星野 凛",
            text = "不知不觉天都快黑了呢。暮色里的教室安静得只剩下风声，但只要打开这扇窗，我们就能随时见面。",
            mood = SceneMood.TWILIGHT,
            expression = CharExpression.SMILE,
            charOffsetX = -0.05f,
            suggestedDepth = DepthPreset.STANDARD,
        ),
        DialogueLine(
            speaker = "星野 凛",
            text = "那个……如果以后接上吉里吉里和 ONScripter 内核，是不是我所有的故事，都能在这扇窗里重新演给你看？",
            mood = SceneMood.TWILIGHT,
            expression = CharExpression.BLUSH,
            charOffsetX = 0.0f,
            suggestedDepth = DepthPreset.DEEP,
        ),
    )
}
