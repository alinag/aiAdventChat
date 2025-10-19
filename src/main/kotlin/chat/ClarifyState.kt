package chat

data class ClarifyState(
    val topic: String,
    val questions: List<String>,
    val answers: MutableList<String> = mutableListOf()
) {
    val nextIndex get() = answers.size
    val hasNext get() = nextIndex < questions.size
    fun nextQuestion(): String = questions[nextIndex]
}