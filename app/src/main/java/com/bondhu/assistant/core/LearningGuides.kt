package com.bondhu.assistant.core

data class LessonStep(
    val title: String,
    val instruction: String,
    val emoji: String
)

data class LearningLesson(
    val id: String,
    val title: String,
    val emoji: String,
    val summary: String,
    val steps: List<LessonStep>
)

/**
 * Calm, patient step-by-step guides in Bengali + English for elderly parents who want to learn.
 */
object LearningGuides {
    val lessons: List<LearningLesson> = listOf(
        LearningLesson(
            id = "wa_call",
            title = "WhatsApp Call / Video Call",
            emoji = "📞",
            summary = "Call family on WhatsApp easily",
            steps = listOf(
                LessonStep("Step 1", "সবুজ রঙের WhatsApp আইকনটিতে একবার ট্যাপ করুন। (Tap the green WhatsApp icon.)", "💚"),
                LessonStep("Step 2", "যাকে ফোন করতে চান, তাঁর নামের উপর ট্যাপ করুন। (Tap the person's name.)", "👤"),
                LessonStep("Step 3", "উপরের ডানদিকে ফোন চিহ্নে ট্যাপ করলে Voice Call, আর ক্যামেরা চিহ্নে ট্যাপ করলে Video Call হবে।", "🎥"),
                LessonStep("Step 4", "কথা শেষ হলে লাল ফোন বাটনে ট্যাপ করে কাটুন। (Tap the red button to hang up.)", "🔴")
            )
        ),
        LearningLesson(
            id = "wa_voice",
            title = "Send a Voice Message",
            emoji = "🎤",
            summary = "Speak instead of typing",
            steps = listOf(
                LessonStep("Step 1", "WhatsApp খুলে পরিবারের চ্যাট খুলুন। (Open the chat in WhatsApp.)", "💬"),
                LessonStep("Step 2", "নিচে ডানদিকে সবুজ মাইক বাটনে আঙুল চেপে ধরুন। (Hold the green microphone button.)", "🎤"),
                LessonStep("Step 3", "স্বাভাবিকভাবে কথা বলুন। (Speak calmly while holding it.)", "🗣️"),
                LessonStep("Step 4", "কথা শেষ হলে আঙুল ছেড়ে দিন — মেসেজ চলে যাবে! (Lift your finger to send!)", "✅")
            )
        ),
        LearningLesson(
            id = "volume",
            title = "Turn Volume Up or Down",
            emoji = "🔊",
            summary = "Hear calls and videos clearly",
            steps = listOf(
                LessonStep("Step 1", "ফোনের পাশে লম্বা বাটনটি দেখুন। (Look at the long button on the side of your phone.)", "📱"),
                LessonStep("Step 2", "উপরের অংশ চাপলে আওয়াজ বাড়বে। (Press the top part to make it louder.)", "🔼"),
                LessonStep("Step 3", "নিচের অংশ চাপলে আওয়াজ কমবে। (Press the bottom part to make it softer.)", "🔽"),
                LessonStep("Step 4", "অথবা শুধু বন্ধুকে বলুন: 'Volume বাড়াও'! (Or just ask Bondhu!)", "🌱")
            )
        ),
        LearningLesson(
            id = "photos",
            title = "Find Your Recent Photos",
            emoji = "🖼️",
            summary = "View family pictures anytime",
            steps = listOf(
                LessonStep("Step 1", "Photos বা Gallery অ্যাপটিতে ট্যাপ করুন। (Tap the Photos or Gallery app.)", "🖼️"),
                LessonStep("Step 2", "সবচেয়ে নতুন ছবিগুলি একদম উপরে বা নিচে দেখা যাবে। (Newest photos appear together.)", "✨"),
                LessonStep("Step 3", "যেকোনো ছবির উপর ট্যাপ করলে বড় হয়ে যাবে। (Tap a photo to see it big.)", "🔍"),
                LessonStep("Step 4", "দুই আঙুলে টেনে ছবিটি আরও বড় করতে পারবেন। (Pinch outward to zoom in.)", "👌")
            )
        ),
        LearningLesson(
            id = "wifi",
            title = "Turn Wi-Fi On or Off",
            emoji = "📶",
            summary = "Connect to home internet",
            steps = listOf(
                LessonStep("Step 1", "স্ক্রিনের একদম উপর থেকে আঙুল নিচে নামান। (Swipe down from the very top edge.)", "👇"),
                LessonStep("Step 2", "পাখার মতো Wi-Fi চিহ্নটি খুঁজুন। (Look for the fan-shaped Wi-Fi icon.)", "📶"),
                LessonStep("Step 3", "একবার ট্যাপ করলে চালু বা বন্ধ হবে। (Tap once to turn it ON or OFF.)", "🔘"),
                LessonStep("Step 4", "দরকার হলে বন্ধুকে বলুন 'Wi-Fi খোলো'। (Or ask Bondhu to open Wi-Fi.)", "🌱")
            )
        ),
        LearningLesson(
            id = "scam",
            title = "Stay Safe From Scam Calls",
            emoji = "🛡️",
            summary = "Protect money & OTPs",
            steps = listOf(
                LessonStep("Step 1", "ব্যাংক, বিদ্যুৎ বা পুলিশ কখনো ফোনে OTP বা PIN চায় না। (Banks never ask for OTP or PIN.)", "🚫"),
                LessonStep("Step 2", "কেউ বললে 'আজ রাতে কারেন্ট কেটে যাবে' বা 'লটারি জিতেছেন' — ভয় পাবেন না।", "⚠️"),
                LessonStep("Step 3", "অজানা কোনো লিংকে কখনো ট্যাপ করবেন না। (Never tap unknown links.)", "🔒"),
                LessonStep("Step 4", "সন্দেহ হলে সাথে সাথে ফোন কেটে লাল Help বাটনে ট্যাপ করে পরিবারকে জিজ্ঞাসা করুন।", "❤️")
            )
        )
    )
}
