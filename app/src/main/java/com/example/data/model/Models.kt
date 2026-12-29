package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Entity(tableName = "users")
data class User(
    @PrimaryKey val email: String,
    val name: String,
    val role: String, // "ADMIN", "HOSPITAL", "DOCTOR", "PATIENT"
    val passwordHash: String,
    val clinicSpecialty: String = "",
    val hospitalName: String = "",
    val patientId: String? = null, // PATXXXXXX
    val bloodGroup: String? = null, // A+, B-, etc.
    val assignedHospitalEmail: String? = null,
    val registrationDate: Long = System.currentTimeMillis(),
    val hospitalType: String? = null,
    val registrationNumber: String? = null,
    val licenseNumber: String? = null,
    val address: String? = null,
    val state: String? = null,
    val country: String? = null,
    val pinCode: String? = null,
    val phoneNumber: String? = null,
    val website: String? = null,
    val adminName: String? = null,
    val adminPhone: String? = null,
    val languagePref: String = "en",
    val approved: Boolean = false, 
    val isSuspended: Boolean = false, 
    val connectedDoctorEmail: String? = null, 
    val isOnline: Boolean = false, 
    // Activity Information
    val dailySteps: Int = 0,
    val walkingTimeSeconds: Int = 0,
    val sittingTimeSeconds: Int = 0,
    val standingTimeSeconds: Int = 0,
    val joggingTimeSeconds: Int = 0,
    val distanceKm: Double = 0.0,
    val activityCalories: Int = 0,
    // Nutrition Information
    val mealsLoggedCount: Int = 0,
    val caloriesConsumed: Int = 0,
    val waterIntakeMl: Int = 0,
    // Medical Information
    val appointmentsCount: Int = 0,
    val prescriptionsCount: Int = 0,
    val consultationHistoryStr: String = "",
    val heightCm: Float = 0f,
    val weightKg: Float = 0f,
    val lastUpdatedTime: Long = 0L,
    val trackingEnabled: Boolean = false,
    val age: Int = 28,
    val gender: String = "Female",
    val city: String? = null,
    // WHO GPAQ Weekly Summary Fields
    val gpaqMetMinutesPerWeek: Double = 0.0,
    val gpaqMeetsWho: Boolean = false,
    val gpaqCategory: String = "Not Assessed",
    val gpaqAvgDailyActiveMins: Double = 0.0,
    val gpaqSittingMinutesPerDay: Int = 0,
    val gpaqWorkPercent: Double = 0.0,
    val gpaqTravelPercent: Double = 0.0,
    val gpaqRecreationPercent: Double = 0.0,
    val gpaqDidVigorous: Boolean = false,
    val lastGpaqTimestamp: Long = 0L,
    // Weekly Waist Circumference Summary Fields (recorded by Doctor)
    val latestWaistCm: Double = 0.0,
    val lastWaistTimestamp: Long = 0L
)

@Entity(tableName = "nutrition_db")
data class NutritionItem(
    @PrimaryKey val name: String, // e.g. "Roti", "Rice"
    val defaultUnit: String, // e.g. "piece", "grams", "bowl"
    val baseQuantity: Double, // e.g. 1.0 or 100.0
    val calories: Double,
    val carbs: Double,
    val protein: Double,
    val fat: Double,
    val fiber: Double
)

@Entity(tableName = "food_logs")
data class FoodLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientEmail: String,
    val foodName: String,
    val quantity: Double, // Replacement for weightGrams
    val unit: String = "grams",
    val calories: Double = 0.0,
    val carbs: Double = 0.0,
    val protein: Double = 0.0,
    val fat: Double = 0.0,
    val fiber: Double = 0.0,
    val timestamp: Long = System.currentTimeMillis(),
    val mealType: String, // "Breakfast", "Lunch", "Dinner", "Snack"
    val isLate: Boolean = false,
    val isSynced: Boolean = false
) {
    val formattedTime: String
        get() = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(timestamp))
    val formattedDate: String
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(timestamp))
}

@Entity(tableName = "health_metrics")
data class HealthMetric(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientEmail: String,
    val weightKg: Float,
    val wellnessScore: Int,
    val date: Long = System.currentTimeMillis()
)

@Entity(tableName = "blood_sugar_logs")
data class BloodSugarLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientEmail: String,
    val beforeMealMgDl: Float, // Fasting / Before Meal
    val afterMealMgDl: Float,  // Postprandial / After Meal
    val notes: String = "",
    val timestamp: Long = System.currentTimeMillis()
) {
    val formattedDate: String
        get() = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(timestamp))
    val formattedTime: String
        get() = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(timestamp))
    val shortDate: String
        get() = SimpleDateFormat("MM/dd", Locale.getDefault()).format(Date(timestamp))
}

@Entity(tableName = "chat_messages")
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val senderEmail: String,
    val receiverEmail: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis(),
    val attachmentPath: String? = null
) {
    val formattedTime: String
        get() = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(timestamp))
}

@Entity(tableName = "call_sessions")
data class CallSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val doctorEmail: String,
    val patientEmail: String,
    val status: String, // "REQUESTED", "ACTIVE", "COMPLETED", "REJECTED"
    val requestedBy: String, // "PATIENT", "DOCTOR"
    val roomName: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "admin_requests")
data class AdminRequest(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val doctorEmail: String,
    val doctorName: String,
    val requestType: String, // "CALLBACK" or "EMAIL"
    val description: String,
    val status: String = "PENDING", // "PENDING", "RESOLVED"
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "gpaq_assessments")
data class GpaqAssessment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientEmail: String,
    // Raw WHO GPAQ P1-P16 responses
    val p1VigorousWork: Boolean = false,
    val p2VigorousWorkDays: Int = 0,
    val p3aVigorousWorkHours: Int = 0,
    val p3bVigorousWorkMinutes: Int = 0,
    val p4ModerateWork: Boolean = false,
    val p5ModerateWorkDays: Int = 0,
    val p6aModerateWorkHours: Int = 0,
    val p6bModerateWorkMinutes: Int = 0,
    val p7TravelActive: Boolean = false,
    val p8TravelDays: Int = 0,
    val p9aTravelHours: Int = 0,
    val p9bTravelMinutes: Int = 0,
    val p10VigorousRecreation: Boolean = false,
    val p11VigorousRecreationDays: Int = 0,
    val p12aVigorousRecreationHours: Int = 0,
    val p12bVigorousRecreationMinutes: Int = 0,
    val p13ModerateRecreation: Boolean = false,
    val p14ModerateRecreationDays: Int = 0,
    val p15aModerateRecreationHours: Int = 0,
    val p15bModerateRecreationMinutes: Int = 0,
    val p16aSittingHours: Int = 0,
    val p16bSittingMinutes: Int = 0,
    // Computed WHO GPAQ indicators
    val totalWeeklyMetMinutes: Double = 0.0, // Ptotal
    val meetsWhoRecommendations: Boolean = false, // Ptotal >= 600
    val whoClassification: String = "Does not meet WHO recommendations",
    val totalWeeklyActiveMinutes: Int = 0,
    val avgDailyActiveMinutes: Double = 0.0, // Ptotalday
    val workAvgDailyMinutes: Double = 0.0, // Pworkday
    val travelAvgDailyMinutes: Double = 0.0, // Ptravelday
    val recreationAvgDailyMinutes: Double = 0.0, // Precday
    val percentWork: Double = 0.0,
    val percentTravel: Double = 0.0,
    val percentRecreation: Double = 0.0,
    val didWorkActivity: Boolean = false,
    val didTravelActivity: Boolean = false,
    val didRecreationActivity: Boolean = false,
    val didVigorousActivity: Boolean = false,
    val sittingMinutesPerDay: Int = 0, // P16
    val timestamp: Long = System.currentTimeMillis()
) {
    val formattedDate: String
        get() = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(timestamp))
    val formattedTime: String
        get() = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(timestamp))
}

@Entity(tableName = "activity_sessions")
data class ActivitySession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientEmail: String,
    val steps: Int,
    val walkingTimeSeconds: Int,
    val sittingTimeSeconds: Int,
    val standingTimeSeconds: Int,
    val joggingTimeSeconds: Int,
    val distanceKm: Double,
    val caloriesBurned: Int,
    val timestamp: Long = System.currentTimeMillis()
) {
    val formattedDate: String
        get() = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(timestamp))
    val formattedTime: String
        get() = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(timestamp))

    val totalDurationMinutes: Double
        get() {
            val secs = walkingTimeSeconds + sittingTimeSeconds + standingTimeSeconds + joggingTimeSeconds
            return if (secs > 0) secs / 60.0 else (steps * 0.012)
        }
}

@Entity(tableName = "reminders")
data class Reminder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val doctorEmail: String,
    val patientEmail: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
) {
    val formattedTime: String
        get() = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(timestamp))
    val formattedDate: String
        get() = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(timestamp))
}

@Entity(
    tableName = "waist_circumference_logs",
    indices = [androidx.room.Index(value = ["patientEmail", "weekKey"], unique = true)]
)
data class WaistCircumferenceLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patientEmail: String,
    val doctorEmail: String,
    val waistCm: Double,
    val date: String, // YYYY-MM-DD
    val weekKey: String, // YYYY-Wxx
    val notes: String = "",
    val timestamp: Long = System.currentTimeMillis()
) {
    val formattedDate: String
        get() = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(timestamp))
}
