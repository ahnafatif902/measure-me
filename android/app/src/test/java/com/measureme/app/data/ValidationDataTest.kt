package com.measureme.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationDataTest {

    private fun record(
        mode: String = "Reference",
        imageFileName: String = "20261021_102030_Reference.jpg",
        groundTruthCm: Double = 171.5,
        objectName: String = "A4",
        fallbackUsed: Boolean = false,
    ) = MeasurementRecord(
        timestamp = "2026-10-21T10:20:30.000+0600",
        imageFileName = imageFileName,
        mode = mode,
        estimatedHeightCm = 170.04,
        rangeLowCm = 165.04,
        rangeHighCm = 175.04,
        groundTruthCm = groundTruthCm,
        autoClassifiedObject = objectName,
        estimatedObjectWidthCm = 21.1,
        referenceWidthUsedCm = 21.0,
        fallbackUsed = fallbackUsed,
        pitchAngleDeg = 2.5,
        referenceObjectDimensions = "21.0x29.7 cm",
    )

    @Test
    fun headerMatchesValidationSpec() {
        assertEquals(
            "Timestamp,Image_Filename,Mode,Estimated_cm,Range_Low_cm,Range_High_cm,Ground_Truth_cm," +
                "Image_Path,Ground_Truth_Height_cm,App_Estimated_Height_cm,Margin_cm,Classified_Object," +
                "Auto_Classified_Object,Estimated_Object_Width_cm,Reference_Width_Used_cm,FallbackUsed," +
                "PitchAngle,Reference_Object_Dimensions",
            VALIDATION_CSV_HEADER,
        )
    }

    @Test
    fun csvContainsOneRowPerSavedMeasurement() {
        val csv = ValidationCsvExporter.buildCsv(
            listOf(
                record(),
                record(
                    mode = "Reference",
                    imageFileName = "20261021_103000_Reference.jpg",
                    groundTruthCm = 168.0,
                    objectName = "Notebook",
                    fallbackUsed = true,
                ),
            ),
        )

        val lines = csv.trim().lines()
        assertEquals(3, lines.size)
        assertEquals(
            "2026-10-21T10:20:30.000+0600," +
                "20261021_102030_Reference.jpg,Reference," +
                "170.0,165.0,175.0,171.5," +
                "20261021_102030_Reference.jpg,171.5,170.0,5.0,A4,A4,21.1,21.0,false,2.50,21.0x29.7 cm",
            lines[1],
        )
        assertEquals(
            "2026-10-21T10:20:30.000+0600," +
                "20261021_103000_Reference.jpg,Reference," +
                "170.0,165.0,175.0,168.0," +
                "20261021_103000_Reference.jpg,168.0,170.0,5.0,Notebook,Notebook,21.1,21.0,true,2.50,21.0x29.7 cm",
            lines[2],
        )
    }

    @Test
    fun rowHasAllRequiredStudyColumns() {
        val row = record(groundTruthCm = 160.0).toCsvRow()
        assertEquals(VALIDATION_CSV_HEADER.split(',').size, row.split(",").size)
        assertTrue(row.contains(",A4,A4,21.1,21.0,false,2.50,21.0x29.7 cm"))
        assertTrue(row.contains(",20261021_102030_Reference.jpg,160.0,170.0,5.0,"))
    }

    @Test
    fun exportedCsvStartsWithTheHeader() {
        val csv = ValidationCsvExporter.buildCsv(listOf(record()))
        assertTrue(csv.startsWith(VALIDATION_CSV_HEADER + "\r\n"))
    }

    @Test
    fun imageFileNameFollowsTimestampModePattern() {
        // 2026-10-23T14:30:00+0600
        val millis = 1_793_169_000_000L
        val pattern = Regex("""\d{8}_\d{6}_Reference\.jpg""")
        assertTrue(ValidationStorage.imageFileName(millis, "Reference").matches(pattern))
    }
}
