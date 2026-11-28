package com.measureme.app.pipeline

/** Physical reference recognized from its image size relative to the person. */
enum class ReferenceObject(
    val label: String,
    val logName: String,
    val defaultWidthCm: Double,
    val expectedLongShortRatio: Double,
    val minimumLongShortRatio: Double,
    val maximumLongShortRatio: Double,
) {
    A4_SHEET(
        label = "A4 Sheet",
        logName = "A4",
        defaultWidthCm = 21.0,
        expectedLongShortRatio = 1.41421356,
        minimumLongShortRatio = 1.20,
        maximumLongShortRatio = 1.65,
    ),
    NOTEBOOK_A5(
        label = "Notebook (A5)",
        logName = "Notebook (A5)",
        defaultWidthCm = 14.8,
        expectedLongShortRatio = 1.41421356,
        minimumLongShortRatio = 1.20,
        maximumLongShortRatio = 1.65,
    ),
    WALLET(
        label = "Wallet",
        logName = "Wallet",
        defaultWidthCm = 11.0,
        expectedLongShortRatio = 1.25,
        minimumLongShortRatio = 1.10,
        maximumLongShortRatio = 1.80,
    ),
}

/** Result of estimating a reference's physical short-edge width from the pose. */
data class ReferenceClassification(
    /** Standard used for the ratio when matched; A4 is the safe default when ambiguous. */
    val reference: ReferenceObject,
    val autoClassifiedObject: String,
    val estimatedWidthCm: Double,
    val matchedStandard: Boolean,
    val additionalMarginCm: Int,
)

/** Classifies A4, A5 and wallet references by estimated width relative to the person. */
object ReferenceObjectClassifier {

    const val MIN_LONG_SHORT_RATIO = 1.10
    const val MAX_LONG_SHORT_RATIO = 1.80
    const val EXPECTED_LONG_SHORT_RATIO = 1.375
    const val A4_MIN_WIDTH_CM = 19.5
    /**
     * Field photos (Sean Miles set): a sheet held a little in front of the
     * body projects 23–32 cm at the pose scale, so a flat-vs-plane A4 cannot
     * be rejected just for looking slightly large. 19.5–32.0 covers a flat
     * A4 and an arm-extended one; >32 cm is genuinely not an A4.
     */
    const val A4_MAX_WIDTH_CM = 32.0
    const val NOTEBOOK_MIN_WIDTH_CM = 13.5
    const val NOTEBOOK_MAX_WIDTH_CM = 16.0
    const val WALLET_MIN_WIDTH_CM = 9.5
    const val WALLET_MAX_WIDTH_CM = 12.5
    const val UNMATCHED_MARGIN_CM = 5

    fun classify(
        poseHeightCm: Double,
        personHeightPx: Double,
        objectWidthPx: Double,
    ): ReferenceClassification? {
        if (!poseHeightCm.isFinite() || poseHeightCm <= 0.0 ||
            !personHeightPx.isFinite() || personHeightPx <= 1.0 ||
            !objectWidthPx.isFinite() || objectWidthPx <= 1.0
        ) {
            return null
        }

        val estimatedWidthCm = poseHeightCm * (objectWidthPx / personHeightPx)
        if (!estimatedWidthCm.isFinite() || estimatedWidthCm <= 0.0) return null

        val (selected, label) = when (estimatedWidthCm) {
            in A4_MIN_WIDTH_CM..A4_MAX_WIDTH_CM -> ReferenceObject.A4_SHEET to "A4"
            in NOTEBOOK_MIN_WIDTH_CM..NOTEBOOK_MAX_WIDTH_CM -> ReferenceObject.NOTEBOOK_A5 to "Notebook"
            in WALLET_MIN_WIDTH_CM..WALLET_MAX_WIDTH_CM -> ReferenceObject.WALLET to "Wallet"
            else -> ReferenceObject.A4_SHEET to "Ambiguous"
        }
        val matchedStandard = label != "Ambiguous"
        return ReferenceClassification(
            reference = selected,
            autoClassifiedObject = label,
            estimatedWidthCm = estimatedWidthCm,
            matchedStandard = matchedStandard,
            additionalMarginCm = if (matchedStandard) 0 else UNMATCHED_MARGIN_CM,
        )
    }
}
