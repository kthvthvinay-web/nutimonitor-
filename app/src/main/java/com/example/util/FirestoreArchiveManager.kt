package com.example.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.example.NutriMonitorApp
import com.example.data.model.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * FirestoreArchiveManager handles:
 * 1. Strict 3-Tier Hierarchy Storage:
 *    hospitals/{hospital_id}/doctors/{doctor_id}/patients/{patient_id}/daily_records/{date}
 *    plus patient profile fields, meals, and blood sugar subcollections.
 * 2. Automatic scheduled synchronization (11:00 PM nightly batching + on-launch sync)
 * 3. Super Admin Date-Range ZIP / CSV export & download engine
 */
object FirestoreArchiveManager {
    private const val TAG = "FirestoreArchiveManager"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance()
    }

    @Volatile
    private var usersListenerRegistration: ListenerRegistration? = null

    private fun isFirebaseSignedIn(): Boolean {
        return try {
            FirebaseAuth.getInstance().currentUser != null
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Sanitizes Firestore document IDs. In Firestore, valid document IDs can contain
     * standard characters like @, ., -, _, but forward slash '/' is not allowed as it is a path delimiter.
     */
    fun safeDocId(key: String?): String {
        if (key.isNullOrBlank()) return "general"
        return key.trim().replace("/", "_")
    }

    /**
     * Start the daily background sync loop that automatically commits
     * the day's total summary at 23:00 (11:00 PM) each night.
     */
    fun initDailySyncSchedule(context: Context) {
        scope.launch {
            // Immediate catch-up sync only once Firebase Auth session is active (prevents startup PERMISSION_DENIED)
            if (isFirebaseSignedIn()) {
                try {
                    Log.d(TAG, "Triggering immediate on-launch Firestore catch-up sync for all accounts...")
                    syncAllUsersDirectToFirestore()
                } catch (e: Exception) {
                    Log.w(TAG, "Startup Firestore sync note: ${e.message}")
                }
            } else {
                Log.d(TAG, "Deferring startup Firestore sync until Firebase Auth sign-in completes.")
            }

            Log.d(TAG, "Daily sync schedule active. Instant updates routed to Firestore in real time; nightly archive running at 23:00.")

            // Loop checking for 23:00 (11:00 PM) trigger
            while (isActive) {
                try {
                    val calendar = Calendar.getInstance()
                    val hour = calendar.get(Calendar.HOUR_OF_DAY)
                    val minute = calendar.get(Calendar.MINUTE)

                    // At 23:00 (11:00 PM) trigger the full hierarchy daily summary write
                    if (hour == 23 && minute in 0..5) {
                        Log.d(TAG, "Triggering scheduled 23:00 nightly Firestore archive...")
                        syncFullHierarchy(null, null, callerRole = "SYSTEM")
                        // Sleep 6 minutes to avoid re-triggering during the 23:00-23:05 window
                        delay(6 * 60 * 1000L)
                    } else {
                        // Check every 60 seconds
                        delay(60 * 1000L)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error in scheduled sync loop: ${e.message}")
                    delay(60 * 1000L)
                }
            }
        }
    }

    fun getTodayDateString(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    }

    fun getYesterdayDateString(): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -1)
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(cal.time)
    }

    /**
     * Continuous date list (YYYY-MM-DD) from starting date (registration date or earliest log) to present date (today).
     */
    fun getDatesFromStartToToday(startDateMs: Long, earliestLogDateStr: String? = null): List<String> {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val dates = mutableListOf<String>()

        val cal = Calendar.getInstance()
        val todayCal = Calendar.getInstance()
        todayCal.set(Calendar.HOUR_OF_DAY, 0)
        todayCal.set(Calendar.MINUTE, 0)
        todayCal.set(Calendar.SECOND, 0)
        todayCal.set(Calendar.MILLISECOND, 0)

        cal.timeInMillis = if (startDateMs > 0L) startDateMs else System.currentTimeMillis()
        if (!earliestLogDateStr.isNullOrBlank()) {
            try {
                val logDate = sdf.parse(earliestLogDateStr)
                if (logDate != null && logDate.time < cal.timeInMillis) {
                    cal.time = logDate
                }
            } catch (_: Exception) {}
        }

        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        // Don't start in future
        if (cal.after(todayCal)) {
            cal.time = todayCal.time
        }

        // Limit to max 90 days of history to prevent runaway loops
        val maxPastCal = Calendar.getInstance()
        maxPastCal.add(Calendar.DAY_OF_YEAR, -90)
        if (cal.before(maxPastCal)) {
            cal.time = maxPastCal.time
        }

        while (!cal.after(todayCal)) {
            dates.add(sdf.format(cal.time))
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        val todayStr = sdf.format(Date())
        if (!dates.contains(todayStr)) {
            dates.add(todayStr)
        }

        return dates
    }

    /**
     * Synchronizes all daily_records from starting date to present date for a patient into:
     * 1) Strict 3-tier hierarchy: hospitals/{hospId}/doctors/{docId}/patients/{patEmail}/daily_records/{YYYY-MM-DD}
     * 2) Root collection: patients/{patEmail}/daily_records/{YYYY-MM-DD}
     * Also synchronizes itemized meals and blood sugar subcollections.
     */
    suspend fun syncAllDailyRecordsFromStartToPresent(patient: User) {
        try {
            val db = NutriMonitorApp.database
            val cleanEmail = patient.email.trim().lowercase(Locale.ROOT)
            val hospKey = if (!patient.assignedHospitalEmail.isNullOrBlank()) patient.assignedHospitalEmail.trim().lowercase(Locale.ROOT) else "default_hospital"
            val docKey = if (!patient.connectedDoctorEmail.isNullOrBlank()) patient.connectedDoctorEmail.trim().lowercase(Locale.ROOT) else "unassigned_doctor"
            val safeHosp = safeDocId(hospKey)
            val safeDoc = safeDocId(docKey)

            val allFoodLogs: List<FoodLog> = db.foodLogDao().getLogsForPatientDirect(patient.email)
            val allBloodSugar: List<BloodSugarLog> = db.bloodSugarDao().getLogsForPatientDirect(patient.email)
            val allActivitySessions: List<ActivitySession> = db.activitySessionDao().getActivitySessionsForPatientDirect(patient.email)

            val earliestFoodDate = allFoodLogs.minByOrNull { it.timestamp }?.formattedDate
            val allDates = getDatesFromStartToToday(patient.registrationDate, earliestFoodDate).toMutableSet()
            allFoodLogs.forEach { if (it.formattedDate.isNotBlank()) allDates.add(it.formattedDate) }
            allBloodSugar.forEach {
                val d = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
                allDates.add(d)
            }
            allActivitySessions.forEach {
                val d = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
                allDates.add(d)
            }

            val walkMins = patient.walkingTimeSeconds / 60.0
            val runMins = patient.joggingTimeSeconds / 60.0
            val sitMins = patient.sittingTimeSeconds / 60.0
            val standMins = patient.standingTimeSeconds / 60.0
            val totalActiveMins = walkMins + runMins + standMins

            val hierarchicalPatientRef = firestore.collection("hospitals")
                .document(safeHosp)
                .collection("doctors")
                .document(safeDoc)
                .collection("patients")
                .document(cleanEmail)

            val rootPatientRef = firestore.collection("patients").document(cleanEmail)

            for (dateStr in allDates) {
                val isToday = (dateStr == getTodayDateString())
                val dayFood = allFoodLogs.filter { it.formattedDate == dateStr }
                val dayBlood = allBloodSugar.filter {
                    val d = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
                    d == dateStr
                }
                val daySessions = allActivitySessions.filter {
                    val d = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
                    d == dateStr
                }

                val cal = dayFood.sumOf { it.calories }
                val protein = dayFood.sumOf { it.protein }
                val carbs = dayFood.sumOf { it.carbs }
                val fat = dayFood.sumOf { it.fat }
                val fiber = dayFood.sumOf { it.fiber }

                val daySteps: Int
                val dayDistance: Double
                val dayActiveCalories: Int
                val dayGpaqWeeklyMetMins: Double
                val dayGpaqCategory: String
                val dayWater: Int

                if (daySessions.isNotEmpty()) {
                    daySteps = daySessions.sumOf { it.steps }
                    dayDistance = daySessions.sumOf { it.distanceKm }
                    dayActiveCalories = daySessions.sumOf { it.caloriesBurned }
                    dayGpaqWeeklyMetMins = patient.gpaqMetMinutesPerWeek
                    dayGpaqCategory = patient.gpaqCategory
                    dayWater = if (isToday) patient.waterIntakeMl else 0
                } else if (isToday) {
                    daySteps = patient.dailySteps
                    dayDistance = patient.distanceKm
                    dayActiveCalories = patient.activityCalories
                    dayGpaqWeeklyMetMins = patient.gpaqMetMinutesPerWeek
                    dayGpaqCategory = patient.gpaqCategory
                    dayWater = patient.waterIntakeMl
                } else {
                    daySteps = 0
                    dayDistance = 0.0
                    dayActiveCalories = 0
                    dayGpaqWeeklyMetMins = patient.gpaqMetMinutesPerWeek
                    dayGpaqCategory = patient.gpaqCategory
                    dayWater = 0
                }

                val dailyRecord = hashMapOf<String, Any>(
                    "date" to dateStr,
                    "patientEmail" to cleanEmail,
                    "patientName" to patient.name,
                    "patientId" to (patient.patientId ?: "PAT-${cleanEmail.take(6).uppercase(Locale.ROOT)}"),
                    "hospitalEmail" to hospKey,
                    "hospitalName" to (patient.hospitalName.ifBlank { "Main Health Network" }),
                    "doctorEmail" to docKey,
                    "doctorName" to (if (docKey == "unassigned_doctor") "Unassigned Care Bucket" else (patient.connectedDoctorEmail ?: "Doctor")),
                    "bloodGroup" to (patient.bloodGroup ?: "N/A"),
                    "gender" to patient.gender,
                    "age" to patient.age,
                    "nutrition_summary" to hashMapOf<String, Any>(
                        "totalCalories" to cal,
                        "totalProteinGrams" to protein,
                        "totalCarbsGrams" to carbs,
                        "totalFatGrams" to fat,
                        "totalFiberGrams" to fiber,
                        "mealsCount" to dayFood.size,
                        "waterIntakeMl" to dayWater,
                        "allMeals" to dayFood.map { log ->
                            hashMapOf<String, Any>(
                                "mealType" to log.mealType,
                                "foodName" to log.foodName,
                                "quantity" to log.quantity,
                                "unit" to log.unit,
                                "portionDescription" to "${log.quantity} ${log.unit}",
                                "calories" to log.calories,
                                "proteinGrams" to log.protein,
                                "carbsGrams" to log.carbs,
                                "fatGrams" to log.fat,
                                "fiberGrams" to log.fiber,
                                "time" to log.formattedTime,
                                "formattedDate" to log.formattedDate,
                                "timestamp" to log.timestamp
                            )
                        }
                    ),
                    "activity_summary" to hashMapOf<String, Any>(
                        "totalSteps" to daySteps,
                        "walkingMinutes" to walkMins,
                        "walkingSeconds" to patient.walkingTimeSeconds,
                        "runningMinutes" to runMins,
                        "runningSeconds" to patient.joggingTimeSeconds,
                        "sittingMinutes" to sitMins,
                        "sittingSeconds" to patient.sittingTimeSeconds,
                        "standingMinutes" to standMins,
                        "standingSeconds" to patient.standingTimeSeconds,
                        "totalActiveMinutes" to totalActiveMins,
                        "distanceKm" to dayDistance,
                        "activityCaloriesBurned" to dayActiveCalories,
                        "gpaqWeeklyMetMinutes" to dayGpaqWeeklyMetMins,
                        "gpaqWhoClassification" to dayGpaqCategory,
                        "gpaqMeetsWho" to patient.gpaqMeetsWho,
                        "gpaqSittingMinutesPerDay" to patient.gpaqSittingMinutesPerDay,
                        "postureBreakdown" to "Sitting: ${String.format(Locale.US, "%.1f", sitMins)}m | Standing: ${String.format(Locale.US, "%.1f", standMins)}m | Walking: ${String.format(Locale.US, "%.1f", walkMins)}m | Running: ${String.format(Locale.US, "%.1f", runMins)}m"
                    ),
                    "biomarkers" to hashMapOf<String, Any>(
                        "bloodSugarReadings" to dayBlood.map { b ->
                            hashMapOf<String, Any>(
                                "beforeMealMgDl" to b.beforeMealMgDl,
                                "afterMealMgDl" to b.afterMealMgDl,
                                "notes" to b.notes,
                                "time" to b.formattedTime,
                                "timestamp" to b.timestamp
                            )
                        },
                        "heightCm" to patient.heightCm,
                        "weightKg" to patient.weightKg,
                        "waistCm" to patient.latestWaistCm
                    ),
                    "syncedAt" to System.currentTimeMillis()
                )

                // 1. Hierarchy: hospitals/{hospId}/doctors/{docId}/patients/{patEmail}/daily_records/{YYYY-MM-DD}
                hierarchicalPatientRef.collection("daily_records").document(dateStr)
                    .set(dailyRecord, SetOptions.merge()).await()

                // 2. Root: patients/{patEmail}/daily_records/{YYYY-MM-DD}
                rootPatientRef.collection("daily_records").document(dateStr)
                    .set(dailyRecord, SetOptions.merge()).await()

                // 3. Activity record in both hierarchy and root
                val activityData = hashMapOf<String, Any>(
                    "date" to dateStr,
                    "walkingMinutes" to walkMins,
                    "walkingSeconds" to patient.walkingTimeSeconds,
                    "runningMinutes" to runMins,
                    "runningSeconds" to patient.joggingTimeSeconds,
                    "sittingMinutes" to sitMins,
                    "sittingSeconds" to patient.sittingTimeSeconds,
                    "standingMinutes" to standMins,
                    "standingSeconds" to patient.standingTimeSeconds,
                    "totalActiveMinutes" to totalActiveMins,
                    "totalSteps" to daySteps,
                    "distanceKm" to dayDistance,
                    "activityCaloriesBurned" to dayActiveCalories,
                    "gpaqWeeklyMetMinutes" to dayGpaqWeeklyMetMins,
                    "gpaqWhoClassification" to dayGpaqCategory,
                    "gpaqMeetsWho" to patient.gpaqMeetsWho,
                    "timestamp" to System.currentTimeMillis()
                )
                hierarchicalPatientRef.collection("activities").document(dateStr)
                    .set(activityData, SetOptions.merge()).await()
                rootPatientRef.collection("activities").document(dateStr)
                    .set(activityData, SetOptions.merge()).await()
            }

            // Clean up any legacy meals and blood_sugar subcollections so only activities, daily_records, and sugar_logs remain
            cleanupLegacySubcollections(hierarchicalPatientRef)
            cleanupLegacySubcollections(rootPatientRef)

            // Sync date-grouped sugar_logs (ONLY for dates where blood sugar logs actually exist)
            val bloodDates = allBloodSugar.map {
                SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
            }.distinct()

            for (bDate in bloodDates) {
                val dayBlood = allBloodSugar.filter {
                    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp)) == bDate
                }
                if (dayBlood.isNotEmpty()) {
                    val validBefore = dayBlood.map { it.beforeMealMgDl }.filter { it > 0 }
                    val validAfter = dayBlood.map { it.afterMealMgDl }.filter { it > 0 }
                    val avgBefore = if (validBefore.isNotEmpty()) validBefore.average() else 0.0
                    val avgAfter = if (validAfter.isNotEmpty()) validAfter.average() else 0.0

                    val sugarLogDoc = hashMapOf<String, Any>(
                        "date" to bDate,
                        "patientEmail" to cleanEmail,
                        "patientName" to patient.name,
                        "patientId" to (patient.patientId ?: "PAT-${cleanEmail.take(6).uppercase(Locale.ROOT)}"),
                        "hospitalEmail" to hospKey,
                        "doctorEmail" to docKey,
                        "readingsCount" to dayBlood.size,
                        "averageBeforeMealMgDl" to avgBefore,
                        "averageAfterMealMgDl" to avgAfter,
                        "readings" to dayBlood.map { b ->
                            hashMapOf<String, Any>(
                                "id" to b.id,
                                "beforeMealMgDl" to b.beforeMealMgDl,
                                "afterMealMgDl" to b.afterMealMgDl,
                                "notes" to b.notes,
                                "formattedTime" to b.formattedTime,
                                "timestamp" to b.timestamp
                            )
                        },
                        "syncedAt" to System.currentTimeMillis()
                    )

                    hierarchicalPatientRef.collection("sugar_logs").document(bDate)
                        .set(sugarLogDoc, SetOptions.merge()).await()
                    rootPatientRef.collection("sugar_logs").document(bDate)
                        .set(sugarLogDoc, SetOptions.merge()).await()
                }
            }

            Log.d(TAG, "Successfully synced ${allDates.size} daily_records and ${bloodDates.size} sugar_logs for patient: $cleanEmail")
        } catch (e: Exception) {
            Log.e(TAG, "Error in syncAllDailyRecordsFromStartToPresent for ${patient.email}: ${e.message}", e)
        }
    }

    private suspend fun cleanupLegacySubcollections(patientDocRef: DocumentReference) {
        try {
            val mealsSnapshot = patientDocRef.collection("meals").get().await()
            for (doc in mealsSnapshot.documents) {
                doc.reference.delete().await()
            }
            val sugarSnapshot = patientDocRef.collection("blood_sugar").get().await()
            for (doc in sugarSnapshot.documents) {
                doc.reference.delete().await()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Legacy subcollection cleanup notice: ${e.message}")
        }
    }

    /**
     * Preserves and synchronizes both top-level collections ("patients", "doctors", "hospitals")
     * and the 3-tier hierarchy "hospitals/{hospId}/doctors/{docId}/patients/{patId}".
     */
    suspend fun cleanupLegacyTopLevelCollections(onProgress: ((String) -> Unit)? = null) {
        // Root collections and hierarchy are maintained together so users and dashboards can query either
        Log.d(TAG, "Dual sync active: root collections and 3-tier hierarchy are preserved and synchronized together.")
    }

    /**
     * Synchronizes the complete Hospital -> Doctor -> Connected Patients hierarchy into Cloud Firestore.
     * Path:
     * - hospitals/{hospital_id}
     *   - doctors/{doctor_id}
     *     - patients/{patient_id}
     *       - daily_records/{YYYY-MM-DD}
     *       - meals/{log_id}
     *       - activities/{YYYY-MM-DD}
     *       - blood_sugar/{log_id}
     */
    fun syncFullHierarchy(
        onProgress: ((String) -> Unit)? = null,
        onComplete: ((Boolean, String) -> Unit)? = null,
        callerRole: String = "ADMIN"
    ) {
        scope.launch {
            try {
                // Strict Role Security: Only Administrator or automated 11 PM System scheduler can write to Firestore
                if (!callerRole.equals("ADMIN", ignoreCase = true) && !callerRole.equals("SYSTEM", ignoreCase = true)) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Access Denied: Only Super Admin is authorized to sync to Cloud Firestore.")
                    }
                    return@launch
                }

                val currentAuthUser = try { FirebaseAuth.getInstance().currentUser } catch (_: Throwable) { null }
                if (currentAuthUser == null) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Not signed into Firebase Auth yet. Please sign out and sign back in with your email and password, then retry sync.")
                    }
                    return@launch
                }

                // Ensure the Auth ID token is loaded before opening the Firestore write stream
                try {
                    currentAuthUser.getIdToken(false).await()
                } catch (tokenEx: Exception) {
                    Log.w(TAG, "Auth token fetch notice before Firestore sync: ${tokenEx.message}")
                }
                val activeProjectId = try { firestore.app.options.projectId ?: "unknown" } catch (_: Throwable) { "unknown" }
                Log.d(TAG, "Starting Firestore syncFullHierarchy on project='$activeProjectId' as '${currentAuthUser.email}' (uid=${currentAuthUser.uid})")

                // Step 0: Remove old legacy top-level collections so Firestore shows ONLY the 3-tier hierarchy
                cleanupLegacyTopLevelCollections(onProgress)

                withContext(Dispatchers.Main) { onProgress?.invoke("Loading database users and records...") }
                val db = NutriMonitorApp.database
                val allUsers: List<User> = db.userDao().getAllUsersDirect()
                
                val hospitalUsers = allUsers.filter { it.role.equals("HOSPITAL", ignoreCase = true) }
                val doctorUsers = allUsers.filter { it.role.equals("DOCTOR", ignoreCase = true) }
                val patientUsers = allUsers.filter { it.role.equals("PATIENT", ignoreCase = true) }

                // Gather all distinct hospital identifiers (from registered hospitals or patient/doctor references)
                val hospitalKeys = mutableSetOf<String>()
                hospitalUsers.forEach { hospitalKeys.add(it.email) }
                doctorUsers.forEach { d ->
                    if (!d.assignedHospitalEmail.isNullOrBlank()) hospitalKeys.add(d.assignedHospitalEmail)
                }
                patientUsers.forEach { p ->
                    if (!p.assignedHospitalEmail.isNullOrBlank()) hospitalKeys.add(p.assignedHospitalEmail)
                }
                if (hospitalKeys.isEmpty()) hospitalKeys.add("general_hospital")

                withContext(Dispatchers.Main) { onProgress?.invoke("Syncing ${hospitalKeys.size} hospitals, ${doctorUsers.size} doctors, ${patientUsers.size} patients...") }

                // 1. Sync Hospitals
                for (hospKey in hospitalKeys) {
                    val hospDocId = safeDocId(hospKey)
                    val hospUser = hospitalUsers.find { it.email.equals(hospKey, ignoreCase = true) }
                    val docsForHosp = doctorUsers.filter { (it.assignedHospitalEmail ?: "general_hospital").equals(hospKey, ignoreCase = true) }
                    val patsForHosp = patientUsers.filter { (it.assignedHospitalEmail ?: "general_hospital").equals(hospKey, ignoreCase = true) }

                    val hospitalDocData = hashMapOf<String, Any>(
                        "hospitalEmail" to hospKey,
                        "hospitalName" to (hospUser?.hospitalName?.ifBlank { null } ?: hospUser?.name?.ifBlank { null } ?: "Main Health Network"),
                        "hospitalType" to (hospUser?.hospitalType ?: "Multi-Specialty"),
                        "address" to (hospUser?.address ?: ""),
                        "state" to (hospUser?.state ?: ""),
                        "country" to (hospUser?.country ?: ""),
                        "pinCode" to (hospUser?.pinCode ?: ""),
                        "phoneNumber" to (hospUser?.phoneNumber ?: ""),
                        "registrationNumber" to (hospUser?.registrationNumber ?: ""),
                        "totalDoctorsCount" to docsForHosp.size,
                        "totalPatientsCount" to patsForHosp.size,
                        "approved" to (hospUser?.approved ?: true),
                        "lastActive" to System.currentTimeMillis()
                    )

                    firestore.collection("hospitals").document(hospDocId).set(hospitalDocData, SetOptions.merge()).await()
                    firestore.collection("users").document(hospDocId).set(hospitalDocData, SetOptions.merge()).await()

                    // 2. Sync Doctors under this Hospital
                    // Include assigned doctors or general doctor bucket if patients exist
                    val doctorsToSync = if (docsForHosp.isNotEmpty()) docsForHosp else listOf(
                        User(
                            email = "general_doctor@hospital.com",
                            name = "General Care Team",
                            role = "DOCTOR",
                            passwordHash = "",
                            clinicSpecialty = "General Medicine",
                            hospitalName = hospitalDocData["hospitalName"].toString(),
                            assignedHospitalEmail = hospKey,
                            approved = true
                        )
                    )

                    for (doc in doctorsToSync) {
                        val docDocId = safeDocId(doc.email)
                        val patientsForDoc = patientUsers.filter {
                            val assignedHosp = it.assignedHospitalEmail?.ifBlank { "general_hospital" } ?: "general_hospital"
                            val assignedDoc = it.connectedDoctorEmail?.ifBlank { "" } ?: ""
                            val isAssignedToThisHosp = assignedHosp.equals(hospKey, ignoreCase = true)
                            if (!isAssignedToThisHosp) return@filter false

                            if (assignedDoc.isNotBlank()) {
                                assignedDoc.equals(doc.email, ignoreCase = true)
                            } else {
                                doc == doctorsToSync.first()
                            }
                        }

                        val doctorDocData = hashMapOf<String, Any>(
                            "doctorEmail" to doc.email,
                            "doctorName" to doc.name,
                            "clinicSpecialty" to doc.clinicSpecialty.ifEmpty { "General Physician" },
                            "hospitalEmail" to hospKey,
                            "hospitalName" to hospitalDocData["hospitalName"].toString(),
                            "phoneNumber" to (doc.phoneNumber ?: ""),
                            "licenseNumber" to (doc.licenseNumber ?: ""),
                            "connectedPatientsCount" to patientsForDoc.size,
                            "approved" to doc.approved,
                            "lastActive" to System.currentTimeMillis()
                        )

                        // Set doctor in Hospital subcollection and root collection
                        firestore.collection("hospitals").document(hospDocId)
                            .collection("doctors").document(docDocId)
                            .set(doctorDocData, SetOptions.merge()).await()

                        firestore.collection("doctors").document(docDocId).set(doctorDocData, SetOptions.merge()).await()
                        val cleanDocEmail = doc.email.trim().lowercase(Locale.ROOT)
                        if (cleanDocEmail != docDocId) {
                            firestore.collection("doctors").document(cleanDocEmail).set(doctorDocData, SetOptions.merge()).await()
                        }
                        firestore.collection("users").document(docDocId).set(doctorDocData, SetOptions.merge()).await()

                        // 3. Sync Patients under this Doctor & Hospital
                        for (patient in patientsForDoc) {
                            val patDocId = safeDocId(patient.email)
                            val allFoodLogs: List<FoodLog> = db.foodLogDao().getLogsForPatientDirect(patient.email)
                            val allBloodSugar: List<BloodSugarLog> = db.bloodSugarDao().getLogsForPatientDirect(patient.email)
                            val allActivitySessions: List<ActivitySession> = db.activitySessionDao().getActivitySessionsForPatientDirect(patient.email)

                            val walkMins = patient.walkingTimeSeconds / 60.0
                            val runMins = patient.joggingTimeSeconds / 60.0
                            val sitMins = patient.sittingTimeSeconds / 60.0
                            val standMins = patient.standingTimeSeconds / 60.0
                            val totalActiveMins = walkMins + runMins + standMins

                            val patientDocData = hashMapOf<String, Any>(
                                "patientEmail" to patient.email,
                                "patientName" to patient.name,
                                "patientId" to (patient.patientId ?: "PAT-${patient.email.take(6).uppercase(Locale.ROOT)}"),
                                "age" to patient.age,
                                "gender" to patient.gender,
                                "bloodGroup" to (patient.bloodGroup ?: "N/A"),
                                "heightCm" to patient.heightCm,
                                "weightKg" to patient.weightKg,
                                "hospitalEmail" to hospKey,
                                "hospitalName" to hospitalDocData["hospitalName"].toString(),
                                "doctorEmail" to doc.email,
                                "doctorName" to doc.name,
                                "dailySteps" to patient.dailySteps,
                                "distanceKm" to patient.distanceKm,
                                "activityCalories" to patient.activityCalories,
                                "walkingMinutes" to walkMins,
                                "walkingSeconds" to patient.walkingTimeSeconds,
                                "runningMinutes" to runMins,
                                "runningSeconds" to patient.joggingTimeSeconds,
                                "sittingMinutes" to sitMins,
                                "sittingSeconds" to patient.sittingTimeSeconds,
                                "standingMinutes" to standMins,
                                "standingSeconds" to patient.standingTimeSeconds,
                                "totalActiveMinutes" to totalActiveMins,
                                "gpaqMetMinutesPerWeek" to patient.gpaqMetMinutesPerWeek,
                                "gpaqMeetsWho" to patient.gpaqMeetsWho,
                                "gpaqCategory" to patient.gpaqCategory,
                                "gpaqAvgDailyActiveMins" to patient.gpaqAvgDailyActiveMins,
                                "gpaqSittingMinutesPerDay" to patient.gpaqSittingMinutesPerDay,
                                "gpaqWorkPercent" to patient.gpaqWorkPercent,
                                "gpaqTravelPercent" to patient.gpaqTravelPercent,
                                "gpaqRecreationPercent" to patient.gpaqRecreationPercent,
                                "gpaqDidVigorous" to patient.gpaqDidVigorous,
                                "lastGpaqTimestamp" to patient.lastGpaqTimestamp,
                                "latestWaistCm" to patient.latestWaistCm,
                                "lastWaistTimestamp" to patient.lastWaistTimestamp,
                                "waterIntakeMl" to patient.waterIntakeMl,
                                "caloriesConsumed" to patient.caloriesConsumed,
                                "mealsLoggedCount" to allFoodLogs.size,
                                "approved" to patient.approved,
                                "lastSyncedAt" to System.currentTimeMillis()
                            )

                            // Document reference strictly under Hospital -> Doctor -> Patient hierarchy
                            val hierarchicalPatientRef = firestore.collection("hospitals").document(hospDocId)
                                .collection("doctors").document(docDocId)
                                .collection("patients").document(patDocId)

                            hierarchicalPatientRef.set(patientDocData, SetOptions.merge()).await()

                            // Also save to root collections so users and dashboards find all patients instantly
                            firestore.collection("patients").document(patDocId).set(patientDocData, SetOptions.merge()).await()
                            val cleanPatEmail = patient.email.trim().lowercase(Locale.ROOT)
                            if (cleanPatEmail != patDocId) {
                                firestore.collection("patients").document(cleanPatEmail).set(patientDocData, SetOptions.merge()).await()
                            }
                            firestore.collection("users").document(patDocId).set(patientDocData, SetOptions.merge()).await()

                            // 4. Synchronize all daily records from start date to present date, meals, and blood sugar in hierarchy & root
                            syncAllDailyRecordsFromStartToPresent(patient)
                        }
                    }
                }

                Log.d(TAG, "Full hierarchy successfully synced to Firestore!")
                withContext(Dispatchers.Main) {
                    onProgress?.invoke("Sync complete!")
                    onComplete?.invoke(true, "Successfully synchronized Hospital -> Doctor -> Patient hierarchy and all data to Cloud Firestore!")
                }
            } catch (e: FirebaseFirestoreException) {
                val activeProjectId = try { firestore.app.options.projectId ?: "unknown" } catch (_: Throwable) { "unknown" }
                val activeEmail = try { FirebaseAuth.getInstance().currentUser?.email ?: "signed-out" } catch (_: Throwable) { "signed-out" }
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    val userMsg = "Firestore permission denied on project '$activeProjectId' (user: $activeEmail). Publish firestore.rules in Firebase Console -> Firestore Database -> Rules (Standard/Native mode)."
                    Log.w(TAG, userMsg)
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, userMsg)
                    }
                } else {
                    Log.e(TAG, "Firestore sync error (${e.code}) on '$activeProjectId': ${e.message}", e)
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "Firestore sync failed (${e.code}): ${e.message}")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing full hierarchy to Firestore: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(false, "Firestore sync failed: ${e.message}")
                }
            }
        }
    }

    /**
     * Instantly synchronizes a user (Patient, Doctor, Hospital, Admin) directly into Cloud Firestore:
     * - Under root collections: "patients/{email}", "doctors/{email}", "hospitals/{email}", "users/{email}"
     * - Under strict 3-tier hierarchy: "hospitals/{hospId}/doctors/{docId}/patients/{patId}"
     */
    fun syncUserDirectToFirestore(user: User, uid: String? = null) {
        scope.launch {
            if (!isFirebaseSignedIn()) {
                Log.d(TAG, "Skipping syncUserDirectToFirestore for ${user.email}: not signed into Firebase Auth yet.")
                return@launch
            }
            try {
                val cleanEmail = user.email.trim().lowercase(Locale.ROOT)
                val safeId = safeDocId(cleanEmail)
                val hospKey = if (!user.assignedHospitalEmail.isNullOrBlank()) user.assignedHospitalEmail.trim().lowercase(Locale.ROOT) else "default_hospital"
                val safeHosp = safeDocId(hospKey)

                when (user.role.uppercase(Locale.ROOT)) {
                    "PATIENT" -> {
                        val docKey = if (!user.connectedDoctorEmail.isNullOrBlank()) user.connectedDoctorEmail.trim().lowercase(Locale.ROOT) else "unassigned_doctor"
                        val safeDoc = safeDocId(docKey)

                        val walkMins = user.walkingTimeSeconds / 60.0
                        val runMins = user.joggingTimeSeconds / 60.0
                        val sitMins = user.sittingTimeSeconds / 60.0
                        val standMins = user.standingTimeSeconds / 60.0
                        val totalActiveMins = walkMins + runMins + standMins

                        val patientData = hashMapOf<String, Any>(
                            "patientEmail" to user.email,
                            "email" to user.email,
                            "name" to user.name,
                            "patientName" to user.name,
                            "role" to "PATIENT",
                            "patientId" to (user.patientId ?: "PAT-${cleanEmail.take(6).uppercase(Locale.ROOT)}"),
                            "age" to user.age,
                            "gender" to user.gender,
                            "bloodGroup" to (user.bloodGroup ?: "N/A"),
                            "heightCm" to user.heightCm,
                            "weightKg" to user.weightKg,
                            "hospitalEmail" to hospKey,
                            "hospitalName" to (user.hospitalName.ifBlank { "Main Health Network" }),
                            "doctorEmail" to docKey,
                            "connectedDoctorEmail" to (user.connectedDoctorEmail ?: ""),
                            "assignedHospitalEmail" to hospKey,
                            "dailySteps" to user.dailySteps,
                            "distanceKm" to user.distanceKm,
                            "activityCalories" to user.activityCalories,
                            "walkingMinutes" to walkMins,
                            "walkingSeconds" to user.walkingTimeSeconds,
                            "runningMinutes" to runMins,
                            "runningSeconds" to user.joggingTimeSeconds,
                            "sittingMinutes" to sitMins,
                            "sittingSeconds" to user.sittingTimeSeconds,
                            "standingMinutes" to standMins,
                            "standingSeconds" to user.standingTimeSeconds,
                            "totalActiveMinutes" to totalActiveMins,
                            "gpaqMetMinutesPerWeek" to user.gpaqMetMinutesPerWeek,
                            "gpaqMeetsWho" to user.gpaqMeetsWho,
                            "gpaqCategory" to user.gpaqCategory,
                            "gpaqAvgDailyActiveMins" to user.gpaqAvgDailyActiveMins,
                            "gpaqSittingMinutesPerDay" to user.gpaqSittingMinutesPerDay,
                            "gpaqWorkPercent" to user.gpaqWorkPercent,
                            "gpaqTravelPercent" to user.gpaqTravelPercent,
                            "gpaqRecreationPercent" to user.gpaqRecreationPercent,
                            "gpaqDidVigorous" to user.gpaqDidVigorous,
                            "lastGpaqTimestamp" to user.lastGpaqTimestamp,
                            "latestWaistCm" to user.latestWaistCm,
                            "lastWaistTimestamp" to user.lastWaistTimestamp,
                            "waterIntakeMl" to user.waterIntakeMl,
                            "caloriesConsumed" to user.caloriesConsumed,
                            "mealsLoggedCount" to user.mealsLoggedCount,
                            "approved" to user.approved,
                            "isSuspended" to user.isSuspended,
                            "isOnline" to user.isOnline,
                            "phoneNumber" to (user.phoneNumber ?: ""),
                            "address" to (user.address ?: ""),
                            "city" to (user.city ?: ""),
                            "registrationDate" to user.registrationDate,
                            "lastActive" to System.currentTimeMillis(),
                            "lastSyncedAt" to System.currentTimeMillis()
                        )
                        if (uid != null) patientData["uid"] = uid

                        // 1. Dual-Location Storage: Root patients collection (immediate console visibility)
                        firestore.collection("patients").document(cleanEmail).set(patientData, SetOptions.merge()).await()
                        if (safeId != cleanEmail) {
                            firestore.collection("patients").document(safeId).set(patientData, SetOptions.merge()).await()
                        }
                        if (uid != null) {
                            firestore.collection("patients").document(uid).set(patientData, SetOptions.merge()).await()
                        }

                        // 2. Dual-Location Storage: Root users collection
                        firestore.collection("users").document(cleanEmail).set(patientData, SetOptions.merge()).await()
                        if (safeId != cleanEmail) {
                            firestore.collection("users").document(safeId).set(patientData, SetOptions.merge()).await()
                        }
                        if (uid != null) {
                            firestore.collection("users").document(uid).set(patientData, SetOptions.merge()).await()
                        }

                        // 3. Hierarchy parent metadata
                        val hospitalMeta = hashMapOf<String, Any>(
                            "hospitalEmail" to hospKey,
                            "hospitalName" to (user.hospitalName.ifBlank { "Main Health Network" }),
                            "lastActive" to System.currentTimeMillis()
                        )
                        firestore.collection("hospitals").document(safeHosp).set(hospitalMeta, SetOptions.merge()).await()

                        val doctorMeta = hashMapOf<String, Any>(
                            "doctorEmail" to docKey,
                            "doctorName" to (if (docKey == "unassigned_doctor") "Unassigned Care Bucket" else (user.connectedDoctorEmail ?: "Doctor")),
                            "clinicSpecialty" to (if (docKey == "unassigned_doctor") "Default Care Intake" else "General Medicine"),
                            "hospitalEmail" to hospKey,
                            "lastActive" to System.currentTimeMillis()
                        )
                        firestore.collection("hospitals").document(safeHosp)
                            .collection("doctors").document(safeDoc).set(doctorMeta, SetOptions.merge()).await()

                        // 4. Dual-Location Storage: Strict 3-tier hierarchy: hospitals/{hospId}/doctors/{docId}/patients/{patEmail}
                        firestore.collection("hospitals").document(safeHosp)
                            .collection("doctors").document(safeDoc)
                            .collection("patients").document(cleanEmail).set(patientData, SetOptions.merge()).await()
                        if (safeId != cleanEmail) {
                            firestore.collection("hospitals").document(safeHosp)
                                .collection("doctors").document(safeDoc)
                                .collection("patients").document(safeId).set(patientData, SetOptions.merge()).await()
                        }

                        // 5. Instantly create and sync daily_records from starting date to present date in hierarchy & root
                        syncAllDailyRecordsFromStartToPresent(user)

                        Log.d(TAG, "Instant dual-location Firestore sync succeeded for patient: $cleanEmail")
                    }
                    "DOCTOR" -> {
                        val doctorData = hashMapOf<String, Any>(
                            "doctorEmail" to user.email,
                            "email" to user.email,
                            "doctorName" to user.name,
                            "name" to user.name,
                            "role" to "DOCTOR",
                            "clinicSpecialty" to user.clinicSpecialty.ifEmpty { "General Physician" },
                            "hospitalEmail" to hospKey,
                            "hospitalName" to (user.hospitalName.ifBlank { "Main Health Network" }),
                            "phoneNumber" to (user.phoneNumber ?: ""),
                            "licenseNumber" to (user.licenseNumber ?: ""),
                            "approved" to user.approved,
                            "isSuspended" to user.isSuspended,
                            "isOnline" to user.isOnline,
                            "lastActive" to System.currentTimeMillis(),
                            "lastSyncedAt" to System.currentTimeMillis()
                        )
                        if (uid != null) doctorData["uid"] = uid

                        // 1. Dual-Location Storage: Root doctors collection
                        firestore.collection("doctors").document(cleanEmail).set(doctorData, SetOptions.merge()).await()
                        if (safeId != cleanEmail) {
                            firestore.collection("doctors").document(safeId).set(doctorData, SetOptions.merge()).await()
                        }
                        if (uid != null) {
                            firestore.collection("doctors").document(uid).set(doctorData, SetOptions.merge()).await()
                        }

                        // 2. Root users collection
                        firestore.collection("users").document(cleanEmail).set(doctorData, SetOptions.merge()).await()

                        // 3. Hierarchy parent metadata & doctor document
                        val hospitalMeta = hashMapOf<String, Any>(
                            "hospitalEmail" to hospKey,
                            "hospitalName" to (user.hospitalName.ifBlank { "Main Health Network" }),
                            "lastActive" to System.currentTimeMillis()
                        )
                        firestore.collection("hospitals").document(safeHosp).set(hospitalMeta, SetOptions.merge()).await()

                        firestore.collection("hospitals").document(safeHosp)
                            .collection("doctors").document(cleanEmail).set(doctorData, SetOptions.merge()).await()
                        if (safeId != cleanEmail) {
                            firestore.collection("hospitals").document(safeHosp)
                                .collection("doctors").document(safeId).set(doctorData, SetOptions.merge()).await()
                        }

                        Log.d(TAG, "Instant dual-location Firestore sync succeeded for doctor: $cleanEmail")
                    }
                    "HOSPITAL" -> {
                        val hospitalData = hashMapOf<String, Any>(
                            "hospitalEmail" to user.email,
                            "email" to user.email,
                            "hospitalName" to (user.hospitalName.ifBlank { user.name.ifBlank { "Main Health Network" } }),
                            "name" to user.name,
                            "role" to "HOSPITAL",
                            "hospitalType" to (user.hospitalType ?: "Multi-Specialty"),
                            "address" to (user.address ?: ""),
                            "phoneNumber" to (user.phoneNumber ?: ""),
                            "approved" to user.approved,
                            "lastActive" to System.currentTimeMillis(),
                            "lastSyncedAt" to System.currentTimeMillis()
                        )
                        if (uid != null) hospitalData["uid"] = uid

                        // 1. Dual-Location Storage: Root hospitals collection
                        firestore.collection("hospitals").document(cleanEmail).set(hospitalData, SetOptions.merge()).await()
                        if (safeId != cleanEmail) {
                            firestore.collection("hospitals").document(safeId).set(hospitalData, SetOptions.merge()).await()
                        }
                        if (uid != null) {
                            firestore.collection("hospitals").document(uid).set(hospitalData, SetOptions.merge()).await()
                        }

                        // 2. Root users collection
                        firestore.collection("users").document(cleanEmail).set(hospitalData, SetOptions.merge()).await()

                        Log.d(TAG, "Instant dual-location Firestore sync succeeded for hospital: $cleanEmail")
                    }
                    "ADMIN" -> {
                        val adminData = hashMapOf<String, Any>(
                            "email" to user.email,
                            "name" to user.name,
                            "role" to "ADMIN",
                            "lastActive" to System.currentTimeMillis(),
                            "lastSyncedAt" to System.currentTimeMillis()
                        )
                        firestore.collection("admins").document(cleanEmail).set(adminData, SetOptions.merge()).await()
                        firestore.collection("users").document(cleanEmail).set(adminData, SetOptions.merge()).await()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error in instant Firestore sync for ${user.email}: ${e.message}", e)
            }
        }
    }

    /**
     * Instantly synchronizes a food log into both 3-tier hierarchy and root collections.
     */
    fun syncFoodLogDirectToFirestore(log: FoodLog) {
        scope.launch {
            try {
                val db = NutriMonitorApp.database
                val patientEmail = log.patientEmail.trim().lowercase(Locale.ROOT)
                val user = db.userDao().getUserDirect(patientEmail) ?: return@launch
                val hospKey = if (!user.assignedHospitalEmail.isNullOrBlank()) user.assignedHospitalEmail.trim().lowercase(Locale.ROOT) else "default_hospital"
                val docKey = if (!user.connectedDoctorEmail.isNullOrBlank()) user.connectedDoctorEmail.trim().lowercase(Locale.ROOT) else "unassigned_doctor"
                val safeHosp = safeDocId(hospKey)
                val safeDoc = safeDocId(docKey)
                val cleanEmail = patientEmail

                val mealData = hashMapOf<String, Any>(
                    "id" to log.id,
                    "patientEmail" to cleanEmail,
                    "foodName" to log.foodName,
                    "mealType" to log.mealType,
                    "calories" to log.calories,
                    "proteinGrams" to log.protein,
                    "carbsGrams" to log.carbs,
                    "fatGrams" to log.fat,
                    "fiberGrams" to log.fiber,
                    "quantity" to log.quantity,
                    "unit" to log.unit,
                    "portionDescription" to "${log.quantity} ${log.unit}",
                    "formattedDate" to log.formattedDate,
                    "formattedTime" to log.formattedTime,
                    "timestamp" to log.timestamp
                )

                val hierarchicalPatientRef = firestore.collection("hospitals")
                    .document(safeHosp)
                    .collection("doctors")
                    .document(safeDoc)
                    .collection("patients")
                    .document(cleanEmail)

                // Clean up any legacy subcollections
                cleanupLegacySubcollections(hierarchicalPatientRef)
                cleanupLegacySubcollections(firestore.collection("patients").document(cleanEmail))

                // 1. Update daily summary in both hierarchy and root (meals are inside daily_records)
                val dateStr = if (log.formattedDate.isNotBlank()) log.formattedDate else getTodayDateString()
                uploadDailySummaryForPatient(cleanEmail, dateStr)

                // 2. Update patient profile metrics in both hierarchy and root
                syncUserDirectToFirestore(user)

                Log.d(TAG, "Instant meal Firestore sync succeeded for $cleanEmail: ${log.foodName}")
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing meal to Firestore: ${e.message}", e)
            }
        }
    }

    /**
     * Deletes a food log from Firestore, and refreshes the day's summary.
     */
    fun deleteFoodLogDirectFromFirestore(log: FoodLog) {
        scope.launch {
            try {
                val db = NutriMonitorApp.database
                val patientEmail = log.patientEmail.trim().lowercase(Locale.ROOT)
                val user = db.userDao().getUserDirect(patientEmail) ?: return@launch
                val cleanEmail = patientEmail

                // Re-calculate and update daily summary for that date
                val dateStr = if (log.formattedDate.isNotBlank()) log.formattedDate else getTodayDateString()
                uploadDailySummaryForPatient(cleanEmail, dateStr)

                // Update patient profile metrics
                syncUserDirectToFirestore(user)

                Log.d(TAG, "Successfully refreshed daily records after meal deletion for $cleanEmail")
            } catch (e: Exception) {
                Log.e(TAG, "Error deleting meal from Firestore: ${e.message}", e)
            }
        }
    }

    /**
     * Instantly synchronizes a blood sugar log into both 3-tier hierarchy and root sugar_logs collections.
     */
    fun syncBloodSugarDirectToFirestore(log: BloodSugarLog) {
        scope.launch {
            try {
                val db = NutriMonitorApp.database
                val patientEmail = log.patientEmail.trim().lowercase(Locale.ROOT)
                val user = db.userDao().getUserDirect(patientEmail) ?: return@launch
                val hospKey = if (!user.assignedHospitalEmail.isNullOrBlank()) user.assignedHospitalEmail.trim().lowercase(Locale.ROOT) else "default_hospital"
                val docKey = if (!user.connectedDoctorEmail.isNullOrBlank()) user.connectedDoctorEmail.trim().lowercase(Locale.ROOT) else "unassigned_doctor"
                val safeHosp = safeDocId(hospKey)
                val safeDoc = safeDocId(docKey)
                val cleanEmail = patientEmail

                val hierarchicalPatientRef = firestore.collection("hospitals")
                    .document(safeHosp)
                    .collection("doctors")
                    .document(safeDoc)
                    .collection("patients")
                    .document(cleanEmail)

                // Clean up any legacy subcollections
                cleanupLegacySubcollections(hierarchicalPatientRef)
                cleanupLegacySubcollections(firestore.collection("patients").document(cleanEmail))

                // 1. Write date-grouped record to sugar_logs/{logDate} (for entered dates only)
                val logDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(log.timestamp))
                val allBlood = db.bloodSugarDao().getLogsForPatientDirect(cleanEmail)
                val dayBlood = allBlood.filter {
                    SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp)) == logDate
                }
                val validBefore = dayBlood.map { it.beforeMealMgDl }.filter { it > 0 }
                val validAfter = dayBlood.map { it.afterMealMgDl }.filter { it > 0 }
                val avgBefore = if (validBefore.isNotEmpty()) validBefore.average() else 0.0
                val avgAfter = if (validAfter.isNotEmpty()) validAfter.average() else 0.0

                val sugarLogDoc = hashMapOf<String, Any>(
                    "date" to logDate,
                    "patientEmail" to cleanEmail,
                    "patientName" to user.name,
                    "patientId" to (user.patientId ?: "PAT-${cleanEmail.take(6).uppercase(Locale.ROOT)}"),
                    "hospitalEmail" to hospKey,
                    "doctorEmail" to docKey,
                    "readingsCount" to dayBlood.size,
                    "averageBeforeMealMgDl" to avgBefore,
                    "averageAfterMealMgDl" to avgAfter,
                    "readings" to dayBlood.map { b ->
                        hashMapOf<String, Any>(
                            "id" to b.id,
                            "beforeMealMgDl" to b.beforeMealMgDl,
                            "afterMealMgDl" to b.afterMealMgDl,
                            "notes" to b.notes,
                            "formattedTime" to b.formattedTime,
                            "timestamp" to b.timestamp
                        )
                    },
                    "syncedAt" to System.currentTimeMillis()
                )

                hierarchicalPatientRef.collection("sugar_logs").document(logDate)
                    .set(sugarLogDoc, SetOptions.merge()).await()
                firestore.collection("patients").document(cleanEmail)
                    .collection("sugar_logs").document(logDate)
                    .set(sugarLogDoc, SetOptions.merge()).await()

                // 2. Update daily summary in both hierarchy and root
                uploadDailySummaryForPatient(cleanEmail, logDate)

                // 3. Update patient profile metrics in both locations
                syncUserDirectToFirestore(user)

                Log.d(TAG, "Instant blood sugar Firestore sync succeeded for $cleanEmail")
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing blood sugar to Firestore: ${e.message}", e)
            }
        }
    }

    /**
     * Synchronizes a WHO GPAQ assessment record directly into Firestore under both root and 3-tier hierarchy.
     */
    fun syncGpaqAssessmentDirectToFirestore(assessment: GpaqAssessment) {
        scope.launch {
            try {
                val db = NutriMonitorApp.database
                val cleanEmail = assessment.patientEmail.trim().lowercase(Locale.ROOT)
                val user = db.userDao().getUserDirect(cleanEmail)
                val hospKey = if (!user?.assignedHospitalEmail.isNullOrBlank()) user!!.assignedHospitalEmail!!.trim().lowercase(Locale.ROOT) else "default_hospital"
                val docKey = if (!user?.connectedDoctorEmail.isNullOrBlank()) user!!.connectedDoctorEmail!!.trim().lowercase(Locale.ROOT) else "unassigned_doctor"
                val safeHosp = safeDocId(hospKey)
                val safeDoc = safeDocId(docKey)
                val docId = "gpaq_${assessment.timestamp}"

                val gpaqDoc = hashMapOf<String, Any>(
                    "id" to assessment.id,
                    "patientEmail" to cleanEmail,
                    "p1VigorousWork" to assessment.p1VigorousWork,
                    "p2VigorousWorkDays" to assessment.p2VigorousWorkDays,
                    "p3aVigorousWorkHours" to assessment.p3aVigorousWorkHours,
                    "p3bVigorousWorkMinutes" to assessment.p3bVigorousWorkMinutes,
                    "p4ModerateWork" to assessment.p4ModerateWork,
                    "p5ModerateWorkDays" to assessment.p5ModerateWorkDays,
                    "p6aModerateWorkHours" to assessment.p6aModerateWorkHours,
                    "p6bModerateWorkMinutes" to assessment.p6bModerateWorkMinutes,
                    "p7TravelActive" to assessment.p7TravelActive,
                    "p8TravelDays" to assessment.p8TravelDays,
                    "p9aTravelHours" to assessment.p9aTravelHours,
                    "p9bTravelMinutes" to assessment.p9bTravelMinutes,
                    "p10VigorousRecreation" to assessment.p10VigorousRecreation,
                    "p11VigorousRecreationDays" to assessment.p11VigorousRecreationDays,
                    "p12aVigorousRecreationHours" to assessment.p12aVigorousRecreationHours,
                    "p12bVigorousRecreationMinutes" to assessment.p12bVigorousRecreationMinutes,
                    "p13ModerateRecreation" to assessment.p13ModerateRecreation,
                    "p14ModerateRecreationDays" to assessment.p14ModerateRecreationDays,
                    "p15aModerateRecreationHours" to assessment.p15aModerateRecreationHours,
                    "p15bModerateRecreationMinutes" to assessment.p15bModerateRecreationMinutes,
                    "p16aSittingHours" to assessment.p16aSittingHours,
                    "p16bSittingMinutes" to assessment.p16bSittingMinutes,
                    "totalWeeklyMetMinutes" to assessment.totalWeeklyMetMinutes,
                    "meetsWhoRecommendations" to assessment.meetsWhoRecommendations,
                    "whoClassification" to assessment.whoClassification,
                    "totalWeeklyActiveMinutes" to assessment.totalWeeklyActiveMinutes,
                    "avgDailyActiveMinutes" to assessment.avgDailyActiveMinutes,
                    "workAvgDailyMinutes" to assessment.workAvgDailyMinutes,
                    "travelAvgDailyMinutes" to assessment.travelAvgDailyMinutes,
                    "recreationAvgDailyMinutes" to assessment.recreationAvgDailyMinutes,
                    "percentWork" to assessment.percentWork,
                    "percentTravel" to assessment.percentTravel,
                    "percentRecreation" to assessment.percentRecreation,
                    "didWorkActivity" to assessment.didWorkActivity,
                    "didTravelActivity" to assessment.didTravelActivity,
                    "didRecreationActivity" to assessment.didRecreationActivity,
                    "didVigorousActivity" to assessment.didVigorousActivity,
                    "sittingMinutesPerDay" to assessment.sittingMinutesPerDay,
                    "timestamp" to assessment.timestamp
                )

                firestore.collection("patients").document(cleanEmail)
                    .collection("gpaq_assessments").document(docId)
                    .set(gpaqDoc, SetOptions.merge()).await()

                firestore.collection("hospitals").document(safeHosp)
                    .collection("doctors").document(safeDoc)
                    .collection("patients").document(cleanEmail)
                    .collection("gpaq_assessments").document(docId)
                    .set(gpaqDoc, SetOptions.merge()).await()

                Log.d(TAG, "Instant GPAQ assessment Firestore sync succeeded for $cleanEmail")
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing GPAQ assessment to Firestore: ${e.message}", e)
            }
        }
    }

    /**
     * Instantly synchronizes a weekly doctor-recorded waist circumference entry (with date)
     * into both root and 3-tier hierarchy under waist_logs/{weekKey}.
     */
    fun syncWaistLogDirectToFirestore(log: WaistCircumferenceLog) {
        scope.launch {
            try {
                val db = NutriMonitorApp.database
                val cleanEmail = log.patientEmail.trim().lowercase(Locale.ROOT)
                val user = db.userDao().getUserDirect(cleanEmail)
                val hospKey = if (!user?.assignedHospitalEmail.isNullOrBlank()) user!!.assignedHospitalEmail!!.trim().lowercase(Locale.ROOT) else "default_hospital"
                val docKey = if (!user?.connectedDoctorEmail.isNullOrBlank()) user!!.connectedDoctorEmail!!.trim().lowercase(Locale.ROOT) else "unassigned_doctor"
                val safeHosp = safeDocId(hospKey)
                val safeDoc = safeDocId(docKey)
                val docId = log.weekKey.ifBlank { WaistCircumferenceHelper.getWeekKey(log.timestamp) }

                val waistDoc = hashMapOf<String, Any>(
                    "id" to log.id,
                    "patientEmail" to cleanEmail,
                    "doctorEmail" to log.doctorEmail.trim().lowercase(Locale.ROOT),
                    "waistCm" to log.waistCm,
                    "date" to log.date,
                    "weekKey" to docId,
                    "notes" to log.notes,
                    "timestamp" to log.timestamp
                )

                firestore.collection("patients").document(cleanEmail)
                    .collection("waist_logs").document(docId)
                    .set(waistDoc, SetOptions.merge()).await()

                firestore.collection("hospitals").document(safeHosp)
                    .collection("doctors").document(safeDoc)
                    .collection("patients").document(cleanEmail)
                    .collection("waist_logs").document(docId)
                    .set(waistDoc, SetOptions.merge()).await()

                Log.d(TAG, "Instant waist_logs Firestore sync succeeded for $cleanEmail ($docId)")
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing waist log to Firestore: ${e.message}", e)
            }
        }
    }

    /**
     * Syncs all users stored locally in SQLite to Cloud Firestore immediately.
     */
    fun syncAllUsersDirectToFirestore() {
        scope.launch {
            if (!isFirebaseSignedIn()) {
                Log.d(TAG, "Skipping syncAllUsersDirectToFirestore: user not signed into Firebase Auth yet.")
                return@launch
            }
            try {
                val db = NutriMonitorApp.database
                val allUsers = db.userDao().getAllUsersDirect()
                for (user in allUsers) {
                    syncUserDirectToFirestore(user)
                }
                Log.d(TAG, "Catch-up sync of all ${allUsers.size} users to Firestore completed.")
            } catch (e: Exception) {
                Log.e(TAG, "Error in syncAllUsersDirectToFirestore: ${e.message}", e)
            }
        }
    }

    /**
     * Restore all accounts from Cloud Firestore (alias used by AppViewModel and sync routines)
     */
    fun restoreAllAccountsFromCloud(onComplete: ((Int) -> Unit)? = null) {
        fetchAndSyncAllAccountsFromFirestore(onComplete)
    }

    /**
     * Fetches all registered accounts from Cloud Firestore (users, patients, doctors, hospitals)
     * and restores/populates them into the local Room database so all accounts are immediately visible.
     */
    fun fetchAndSyncAllAccountsFromFirestore(onComplete: ((Int) -> Unit)? = null) {
        scope.launch {
            if (!isFirebaseSignedIn()) {
                Log.d(TAG, "Skipping fetchAndSyncAllAccountsFromFirestore: user not signed into Firebase Auth yet.")
                withContext(Dispatchers.Main) { onComplete?.invoke(0) }
                return@launch
            }
            try {
                val db = NutriMonitorApp.database
                val fetchedCount = java.util.concurrent.atomic.AtomicInteger(0)

                // 1. Fetch from 'users' collection
                val usersSnap = firestore.collection("users").get().await()
                for (doc in usersSnap.documents) {
                    val rawEmail = doc.getString("email") ?: doc.getString("patientEmail") ?: doc.getString("doctorEmail") ?: doc.getString("hospitalEmail") ?: doc.id
                    val email = rawEmail.trim().lowercase(Locale.ROOT)
                    if (email.contains("@")) {
                        val existing = db.userDao().getUserDirect(email)
                        val name = doc.getString("name") ?: doc.getString("patientName") ?: doc.getString("doctorName") ?: doc.getString("hospitalName") ?: existing?.name ?: "User"
                        val docRole = doc.getString("role")?.uppercase(Locale.ROOT)
                        val role = if (email == "kthvthvinay@gmail.com" || email == "uditsatija2018@gmail.com" || docRole == "ADMIN" || docRole == "SUPER_ADMIN") {
                            "ADMIN"
                        } else if (docRole == "DOCTOR" || !doc.getString("clinicSpecialty").isNullOrBlank()) {
                            "DOCTOR"
                        } else if (docRole == "HOSPITAL" || !doc.getString("hospitalType").isNullOrBlank() || !doc.getString("licenseNumber").isNullOrBlank()) {
                            "HOSPITAL"
                        } else if (existing != null && (existing.role == "ADMIN" || existing.role == "DOCTOR" || existing.role == "HOSPITAL")) {
                            existing.role
                        } else {
                            docRole ?: (if (doc.contains("patientId")) "PATIENT" else "PATIENT")
                        }

                        val user = (existing ?: User(
                            email = email,
                            name = name,
                            role = role,
                            passwordHash = doc.getString("passwordHash") ?: "password"
                        )).copy(
                            name = name,
                            role = role,
                            passwordHash = doc.getString("passwordHash") ?: existing?.passwordHash ?: "password",
                            approved = doc.getBoolean("approved") ?: existing?.approved ?: true,
                            isSuspended = doc.getBoolean("isSuspended") ?: existing?.isSuspended ?: false,
                            assignedHospitalEmail = doc.getString("assignedHospitalEmail") ?: doc.getString("hospitalEmail") ?: existing?.assignedHospitalEmail,
                            connectedDoctorEmail = doc.getString("connectedDoctorEmail") ?: doc.getString("doctorEmail") ?: existing?.connectedDoctorEmail,
                            hospitalName = doc.getString("hospitalName") ?: existing?.hospitalName ?: "",
                            clinicSpecialty = doc.getString("clinicSpecialty") ?: existing?.clinicSpecialty ?: "",
                            hospitalType = doc.getString("hospitalType") ?: existing?.hospitalType,
                            registrationNumber = doc.getString("registrationNumber") ?: existing?.registrationNumber,
                            licenseNumber = doc.getString("licenseNumber") ?: existing?.licenseNumber,
                            patientId = doc.getString("patientId") ?: existing?.patientId,
                            bloodGroup = doc.getString("bloodGroup") ?: existing?.bloodGroup,
                            age = doc.getLong("age")?.toInt() ?: existing?.age ?: 28,
                            gender = doc.getString("gender") ?: existing?.gender ?: "Female",
                            heightCm = doc.getDouble("heightCm")?.toFloat() ?: existing?.heightCm ?: 0f,
                            weightKg = doc.getDouble("weightKg")?.toFloat() ?: existing?.weightKg ?: 0f,
                            dailySteps = doc.getLong("dailySteps")?.toInt() ?: existing?.dailySteps ?: 0,
                            distanceKm = doc.getDouble("distanceKm") ?: existing?.distanceKm ?: 0.0,
                            activityCalories = doc.getLong("activityCalories")?.toInt() ?: existing?.activityCalories ?: 0,
                            walkingTimeSeconds = doc.getLong("walkingTimeSeconds")?.toInt() ?: existing?.walkingTimeSeconds ?: 0,
                            joggingTimeSeconds = doc.getLong("joggingTimeSeconds")?.toInt() ?: existing?.joggingTimeSeconds ?: 0,
                            sittingTimeSeconds = doc.getLong("sittingTimeSeconds")?.toInt() ?: existing?.sittingTimeSeconds ?: 0,
                            standingTimeSeconds = doc.getLong("standingTimeSeconds")?.toInt() ?: existing?.standingTimeSeconds ?: 0,
                            caloriesConsumed = doc.getLong("caloriesConsumed")?.toInt() ?: existing?.caloriesConsumed ?: 0,
                            waterIntakeMl = doc.getLong("waterIntakeMl")?.toInt() ?: existing?.waterIntakeMl ?: 0,
                            mealsLoggedCount = doc.getLong("mealsLoggedCount")?.toInt() ?: existing?.mealsLoggedCount ?: 0,
                            gpaqMetMinutesPerWeek = doc.getDouble("gpaqMetMinutesPerWeek") ?: existing?.gpaqMetMinutesPerWeek ?: 0.0,
                            gpaqMeetsWho = doc.getBoolean("gpaqMeetsWho") ?: existing?.gpaqMeetsWho ?: false,
                            gpaqCategory = doc.getString("gpaqCategory") ?: existing?.gpaqCategory ?: "Not Assessed",
                            gpaqAvgDailyActiveMins = doc.getDouble("gpaqAvgDailyActiveMins") ?: existing?.gpaqAvgDailyActiveMins ?: 0.0,
                            gpaqSittingMinutesPerDay = doc.getLong("gpaqSittingMinutesPerDay")?.toInt() ?: existing?.gpaqSittingMinutesPerDay ?: 0,
                            gpaqWorkPercent = doc.getDouble("gpaqWorkPercent") ?: existing?.gpaqWorkPercent ?: 0.0,
                            gpaqTravelPercent = doc.getDouble("gpaqTravelPercent") ?: existing?.gpaqTravelPercent ?: 0.0,
                            gpaqRecreationPercent = doc.getDouble("gpaqRecreationPercent") ?: existing?.gpaqRecreationPercent ?: 0.0,
                            gpaqDidVigorous = doc.getBoolean("gpaqDidVigorous") ?: existing?.gpaqDidVigorous ?: false,
                            lastGpaqTimestamp = doc.getLong("lastGpaqTimestamp") ?: existing?.lastGpaqTimestamp ?: 0L,
                            latestWaistCm = doc.getDouble("latestWaistCm") ?: existing?.latestWaistCm ?: 0.0,
                            lastWaistTimestamp = doc.getLong("lastWaistTimestamp") ?: existing?.lastWaistTimestamp ?: 0L,
                            registrationDate = doc.getLong("registrationDate") ?: doc.getLong("timestamp") ?: existing?.registrationDate ?: System.currentTimeMillis()
                        )
                        db.userDao().insertUser(user)
                        fetchedCount.incrementAndGet()
                    }
                }

                // 2. Fetch from 'doctors' collection
                try {
                    val docSnap = firestore.collection("doctors").get().await()
                    for (doc in docSnap.documents) {
                        val rawEmail = doc.getString("email") ?: doc.getString("doctorEmail") ?: doc.id
                        val email = rawEmail.trim().lowercase(Locale.ROOT)
                        if (email.contains("@")) {
                            val existing = db.userDao().getUserDirect(email)
                            val name = doc.getString("name") ?: doc.getString("doctorName") ?: existing?.name ?: "Doctor"
                            val user = (existing ?: User(
                                email = email,
                                name = name,
                                role = "DOCTOR",
                                passwordHash = doc.getString("passwordHash") ?: "password"
                            )).copy(
                                name = name,
                                role = "DOCTOR",
                                approved = doc.getBoolean("approved") ?: existing?.approved ?: true,
                                isSuspended = doc.getBoolean("isSuspended") ?: existing?.isSuspended ?: false,
                                clinicSpecialty = doc.getString("clinicSpecialty") ?: existing?.clinicSpecialty ?: "General Medicine",
                                hospitalName = doc.getString("hospitalName") ?: existing?.hospitalName ?: "",
                                assignedHospitalEmail = doc.getString("assignedHospitalEmail") ?: doc.getString("hospitalEmail") ?: existing?.assignedHospitalEmail
                            )
                            db.userDao().insertUser(user)
                            fetchedCount.incrementAndGet()
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "Doctors collection fetch notice: ${e.message}")
                }

                // 3. Fetch from 'hospitals' collection
                try {
                    val hospSnap = firestore.collection("hospitals").get().await()
                    for (doc in hospSnap.documents) {
                        val rawEmail = doc.getString("email") ?: doc.getString("hospitalEmail") ?: doc.id
                        val email = rawEmail.trim().lowercase(Locale.ROOT)
                        if (email.contains("@")) {
                            val existing = db.userDao().getUserDirect(email)
                            val name = doc.getString("name") ?: doc.getString("hospitalName") ?: existing?.name ?: "Hospital"
                            val user = (existing ?: User(
                                email = email,
                                name = name,
                                role = "HOSPITAL",
                                passwordHash = doc.getString("passwordHash") ?: "password"
                            )).copy(
                                name = name,
                                role = "HOSPITAL",
                                approved = doc.getBoolean("approved") ?: existing?.approved ?: true,
                                isSuspended = doc.getBoolean("isSuspended") ?: existing?.isSuspended ?: false,
                                hospitalType = doc.getString("hospitalType") ?: existing?.hospitalType ?: "General",
                                licenseNumber = doc.getString("licenseNumber") ?: existing?.licenseNumber ?: ""
                            )
                            db.userDao().insertUser(user)
                            fetchedCount.incrementAndGet()
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "Hospitals collection fetch notice: ${e.message}")
                }

                // 4. Fetch from 'patients' root collection (STRICT CHECK: NEVER OVERWRITE ADMIN, DOCTOR, OR HOSPITAL)
                val patSnap = firestore.collection("patients").get().await()
                for (doc in patSnap.documents) {
                    val rawEmail = doc.getString("email") ?: doc.getString("patientEmail") ?: doc.id
                    val email = rawEmail.trim().lowercase(Locale.ROOT)
                    if (email.contains("@")) {
                        val existing = db.userDao().getUserDirect(email)
                        val docRole = doc.getString("role")?.uppercase(Locale.ROOT)
                        
                        // Guard against misfiled admins, doctors, or hospitals
                        if (email == "kthvthvinay@gmail.com" || email == "uditsatija2018@gmail.com" || docRole == "ADMIN" || (existing != null && existing.role == "ADMIN")) {
                            continue
                        }
                        if (docRole == "DOCTOR" || (existing != null && existing.role == "DOCTOR") || !doc.getString("clinicSpecialty").isNullOrBlank()) {
                            continue
                        }
                        if (docRole == "HOSPITAL" || (existing != null && existing.role == "HOSPITAL") || !doc.getString("hospitalType").isNullOrBlank() || !doc.getString("licenseNumber").isNullOrBlank()) {
                            continue
                        }

                        val name = doc.getString("name") ?: doc.getString("patientName") ?: existing?.name ?: "Patient"
                        val user = (existing ?: User(
                            email = email,
                            name = name,
                            role = "PATIENT",
                            passwordHash = doc.getString("passwordHash") ?: "password"
                        )).copy(
                            name = name,
                            role = "PATIENT",
                            approved = doc.getBoolean("approved") ?: existing?.approved ?: true,
                            isSuspended = doc.getBoolean("isSuspended") ?: existing?.isSuspended ?: false,
                            assignedHospitalEmail = doc.getString("assignedHospitalEmail") ?: doc.getString("hospitalEmail") ?: existing?.assignedHospitalEmail,
                            connectedDoctorEmail = doc.getString("connectedDoctorEmail") ?: doc.getString("doctorEmail") ?: existing?.connectedDoctorEmail,
                            hospitalName = doc.getString("hospitalName") ?: existing?.hospitalName ?: "",
                            patientId = doc.getString("patientId") ?: existing?.patientId,
                            bloodGroup = doc.getString("bloodGroup") ?: existing?.bloodGroup,
                            age = doc.getLong("age")?.toInt() ?: existing?.age ?: 28,
                            gender = doc.getString("gender") ?: existing?.gender ?: "Female",
                            heightCm = doc.getDouble("heightCm")?.toFloat() ?: existing?.heightCm ?: 0f,
                            weightKg = doc.getDouble("weightKg")?.toFloat() ?: existing?.weightKg ?: 0f,
                            gpaqMetMinutesPerWeek = doc.getDouble("gpaqMetMinutesPerWeek") ?: existing?.gpaqMetMinutesPerWeek ?: 0.0,
                            gpaqMeetsWho = doc.getBoolean("gpaqMeetsWho") ?: existing?.gpaqMeetsWho ?: false,
                            gpaqCategory = doc.getString("gpaqCategory") ?: existing?.gpaqCategory ?: "Not Assessed",
                            gpaqAvgDailyActiveMins = doc.getDouble("gpaqAvgDailyActiveMins") ?: existing?.gpaqAvgDailyActiveMins ?: 0.0,
                            gpaqSittingMinutesPerDay = doc.getLong("gpaqSittingMinutesPerDay")?.toInt() ?: existing?.gpaqSittingMinutesPerDay ?: 0,
                            gpaqWorkPercent = doc.getDouble("gpaqWorkPercent") ?: existing?.gpaqWorkPercent ?: 0.0,
                            gpaqTravelPercent = doc.getDouble("gpaqTravelPercent") ?: existing?.gpaqTravelPercent ?: 0.0,
                            gpaqRecreationPercent = doc.getDouble("gpaqRecreationPercent") ?: existing?.gpaqRecreationPercent ?: 0.0,
                            gpaqDidVigorous = doc.getBoolean("gpaqDidVigorous") ?: existing?.gpaqDidVigorous ?: false,
                            lastGpaqTimestamp = doc.getLong("lastGpaqTimestamp") ?: existing?.lastGpaqTimestamp ?: 0L,
                            latestWaistCm = doc.getDouble("latestWaistCm") ?: existing?.latestWaistCm ?: 0.0,
                            lastWaistTimestamp = doc.getLong("lastWaistTimestamp") ?: existing?.lastWaistTimestamp ?: 0L,
                            registrationDate = doc.getLong("registrationDate") ?: doc.getLong("timestamp") ?: existing?.registrationDate ?: System.currentTimeMillis()
                        )
                        db.userDao().insertUser(user)
                        fetchedCount.incrementAndGet()
                    }
                }

                Log.d(TAG, "Successfully fetched and restored ${fetchedCount.get()} accounts from Firestore into SQLite.")
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(fetchedCount.get())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error fetching accounts from Firestore: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(0)
                }
            }
        }
    }

    /**
     * Listens in real-time to changes in the users collection to ensure multi-account consistency.
     */
    fun startRealtimeUsersListener() {
        if (!isFirebaseSignedIn()) {
            Log.d(TAG, "Deferring realtime users listener until Firebase Auth sign-in completes.")
            return
        }
        try {
            usersListenerRegistration?.remove()
            usersListenerRegistration = firestore.collection("users").addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.d(TAG, "Realtime users snapshot notice: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    scope.launch {
                        val db = NutriMonitorApp.database
                        for (doc in snapshot.documents) {
                            val rawEmail = doc.getString("email") ?: doc.getString("patientEmail") ?: doc.getString("doctorEmail") ?: doc.getString("hospitalEmail") ?: doc.id
                            val email = rawEmail.trim().lowercase(Locale.ROOT)
                            if (email.contains("@")) {
                                val existing = db.userDao().getUserDirect(email)
                                val name = doc.getString("name") ?: doc.getString("patientName") ?: doc.getString("doctorName") ?: doc.getString("hospitalName") ?: existing?.name ?: "User"
                                val docRole = doc.getString("role")?.uppercase(Locale.ROOT)
                                val role = if (email == "kthvthvinay@gmail.com" || email == "uditsatija2018@gmail.com" || docRole == "ADMIN" || docRole == "SUPER_ADMIN") {
                                    "ADMIN"
                                } else if (docRole == "DOCTOR" || !doc.getString("clinicSpecialty").isNullOrBlank()) {
                                    "DOCTOR"
                                } else if (docRole == "HOSPITAL" || !doc.getString("hospitalType").isNullOrBlank() || !doc.getString("licenseNumber").isNullOrBlank()) {
                                    "HOSPITAL"
                                } else if (existing != null && (existing.role == "ADMIN" || existing.role == "DOCTOR" || existing.role == "HOSPITAL")) {
                                    existing.role
                                } else {
                                    docRole ?: (if (doc.contains("patientId")) "PATIENT" else (existing?.role ?: "PATIENT"))
                                }
                                val user = (existing ?: User(
                                    email = email,
                                    name = name,
                                    role = role,
                                    passwordHash = doc.getString("passwordHash") ?: "password"
                                )).copy(
                                    name = name,
                                    role = role,
                                    approved = doc.getBoolean("approved") ?: existing?.approved ?: true,
                                    isSuspended = doc.getBoolean("isSuspended") ?: existing?.isSuspended ?: false,
                                    assignedHospitalEmail = doc.getString("assignedHospitalEmail") ?: doc.getString("hospitalEmail") ?: existing?.assignedHospitalEmail,
                                    connectedDoctorEmail = doc.getString("connectedDoctorEmail") ?: doc.getString("doctorEmail") ?: existing?.connectedDoctorEmail,
                                    hospitalName = doc.getString("hospitalName") ?: existing?.hospitalName ?: "",
                                    clinicSpecialty = doc.getString("clinicSpecialty") ?: existing?.clinicSpecialty ?: "",
                                    patientId = doc.getString("patientId") ?: existing?.patientId,
                                    bloodGroup = doc.getString("bloodGroup") ?: existing?.bloodGroup,
                                    gpaqMetMinutesPerWeek = doc.getDouble("gpaqMetMinutesPerWeek") ?: existing?.gpaqMetMinutesPerWeek ?: 0.0,
                                    gpaqMeetsWho = doc.getBoolean("gpaqMeetsWho") ?: existing?.gpaqMeetsWho ?: false,
                                    gpaqCategory = doc.getString("gpaqCategory") ?: existing?.gpaqCategory ?: "Not Assessed",
                                    gpaqAvgDailyActiveMins = doc.getDouble("gpaqAvgDailyActiveMins") ?: existing?.gpaqAvgDailyActiveMins ?: 0.0,
                                    gpaqSittingMinutesPerDay = doc.getLong("gpaqSittingMinutesPerDay")?.toInt() ?: existing?.gpaqSittingMinutesPerDay ?: 0,
                                    gpaqWorkPercent = doc.getDouble("gpaqWorkPercent") ?: existing?.gpaqWorkPercent ?: 0.0,
                                    gpaqTravelPercent = doc.getDouble("gpaqTravelPercent") ?: existing?.gpaqTravelPercent ?: 0.0,
                                    gpaqRecreationPercent = doc.getDouble("gpaqRecreationPercent") ?: existing?.gpaqRecreationPercent ?: 0.0,
                                    gpaqDidVigorous = doc.getBoolean("gpaqDidVigorous") ?: existing?.gpaqDidVigorous ?: false,
                                    lastGpaqTimestamp = doc.getLong("lastGpaqTimestamp") ?: existing?.lastGpaqTimestamp ?: 0L,
                                    latestWaistCm = doc.getDouble("latestWaistCm") ?: existing?.latestWaistCm ?: 0.0,
                                    lastWaistTimestamp = doc.getLong("lastWaistTimestamp") ?: existing?.lastWaistTimestamp ?: 0L
                                )
                                db.userDao().insertUser(user)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Error starting realtime users listener: ${e.message}")
        }
    }

    /**
     * Uploads the entire day's nutrition, METs, steps, and blood sugar for a single patient into Firestore hierarchy.
     */
    fun uploadDailySummaryForPatient(
        patientEmail: String,
        dateStr: String = getTodayDateString(),
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        scope.launch {
            try {
                val db = NutriMonitorApp.database
                val user: User? = db.userDao().getUserDirect(patientEmail)
                if (user == null) {
                    withContext(Dispatchers.Main) {
                        onComplete?.invoke(false, "User not found locally")
                    }
                    return@launch
                }

                val allFoodLogs: List<FoodLog> = db.foodLogDao().getLogsForPatientDirect(patientEmail)
                val foodLogs: List<FoodLog> = allFoodLogs.filter { it.formattedDate == dateStr }

                val allBloodSugar: List<BloodSugarLog> = db.bloodSugarDao().getLogsForPatientDirect(patientEmail)
                val bloodSugarLogs: List<BloodSugarLog> = allBloodSugar.filter {
                    val logDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
                    logDate == dateStr
                }

                val totalCalories = foodLogs.sumOf { it.calories }
                val totalProtein = foodLogs.sumOf { it.protein }
                val totalCarbs = foodLogs.sumOf { it.carbs }
                val totalFat = foodLogs.sumOf { it.fat }
                val totalFiber = foodLogs.sumOf { it.fiber }

                val walkMins = user.walkingTimeSeconds / 60.0
                val runMins = user.joggingTimeSeconds / 60.0
                val sitMins = user.sittingTimeSeconds / 60.0
                val standMins = user.standingTimeSeconds / 60.0
                val totalActiveMins = walkMins + runMins + standMins

                val cleanEmail = patientEmail.trim().lowercase(Locale.ROOT)
                val safePat = safeDocId(cleanEmail)
                val hospitalEmail = if (!user.assignedHospitalEmail.isNullOrBlank()) user.assignedHospitalEmail.trim().lowercase(Locale.ROOT) else "default_hospital"
                val doctorEmail = if (!user.connectedDoctorEmail.isNullOrBlank()) user.connectedDoctorEmail.trim().lowercase(Locale.ROOT) else "unassigned_doctor"

                val safeHosp = safeDocId(hospitalEmail)
                val safeDoc = safeDocId(doctorEmail)

                // 1. Build Single Daily Summary Record
                val dailyRecord = hashMapOf<String, Any>(
                    "date" to dateStr,
                    "patientEmail" to cleanEmail,
                    "patientName" to user.name,
                    "patientId" to (user.patientId ?: "PAT-${cleanEmail.take(6).uppercase(Locale.ROOT)}"),
                    "hospitalEmail" to hospitalEmail,
                    "hospitalName" to (if (user.hospitalName.isNotEmpty()) user.hospitalName else "Main Health Network"),
                    "doctorEmail" to doctorEmail,
                    "bloodGroup" to (user.bloodGroup ?: "N/A"),
                    "gender" to user.gender,
                    "age" to user.age,
                    "nutrition_summary" to hashMapOf<String, Any>(
                        "totalCalories" to totalCalories,
                        "totalProteinGrams" to totalProtein,
                        "totalCarbsGrams" to totalCarbs,
                        "totalFatGrams" to totalFat,
                        "totalFiberGrams" to totalFiber,
                        "mealsCount" to foodLogs.size,
                        "waterIntakeMl" to user.waterIntakeMl,
                        "allMeals" to foodLogs.map { log ->
                            hashMapOf<String, Any>(
                                "mealType" to log.mealType,
                                "foodName" to log.foodName,
                                "quantity" to log.quantity,
                                "unit" to log.unit,
                                "portionDescription" to "${log.quantity} ${log.unit}",
                                "calories" to log.calories,
                                "proteinGrams" to log.protein,
                                "carbsGrams" to log.carbs,
                                "fatGrams" to log.fat,
                                "fiberGrams" to log.fiber,
                                "time" to log.formattedTime,
                                "formattedDate" to log.formattedDate,
                                "timestamp" to log.timestamp
                            )
                        }
                    ),
                    "activity_summary" to hashMapOf<String, Any>(
                        "totalSteps" to user.dailySteps,
                        "walkingMinutes" to walkMins,
                        "walkingSeconds" to user.walkingTimeSeconds,
                        "runningMinutes" to runMins,
                        "runningSeconds" to user.joggingTimeSeconds,
                        "sittingMinutes" to sitMins,
                        "sittingSeconds" to user.sittingTimeSeconds,
                        "standingMinutes" to standMins,
                        "standingSeconds" to user.standingTimeSeconds,
                        "totalActiveMinutes" to totalActiveMins,
                        "distanceKm" to user.distanceKm,
                        "activityCaloriesBurned" to user.activityCalories,
                        "gpaqWeeklyMetMinutes" to user.gpaqMetMinutesPerWeek,
                        "gpaqWhoClassification" to user.gpaqCategory,
                        "gpaqMeetsWho" to user.gpaqMeetsWho,
                        "gpaqSittingMinutesPerDay" to user.gpaqSittingMinutesPerDay,
                        "postureBreakdown" to "Sitting: ${String.format(Locale.US, "%.1f", sitMins)}m | Standing: ${String.format(Locale.US, "%.1f", standMins)}m | Walking: ${String.format(Locale.US, "%.1f", walkMins)}m | Running: ${String.format(Locale.US, "%.1f", runMins)}m"
                    ),
                    "biomarkers" to hashMapOf<String, Any>(
                        "bloodSugarReadings" to bloodSugarLogs.map { b ->
                            hashMapOf<String, Any>(
                                "beforeMealMgDl" to b.beforeMealMgDl,
                                "afterMealMgDl" to b.afterMealMgDl,
                                "notes" to b.notes,
                                "time" to b.formattedTime,
                                "timestamp" to b.timestamp
                            )
                        },
                        "heightCm" to user.heightCm,
                        "weightKg" to user.weightKg,
                        "waistCm" to user.latestWaistCm
                    ),
                    "syncedAt" to System.currentTimeMillis(),
                    "syncVersion" to "2.0"
                )

                // 2. Upload into Hospital -> Doctor -> Patient hierarchy AND Root patients collection
                val hierarchicalPatientRef = firestore.collection("hospitals")
                    .document(safeHosp)
                    .collection("doctors")
                    .document(safeDoc)
                    .collection("patients")
                    .document(cleanEmail)

                hierarchicalPatientRef
                    .collection("daily_records")
                    .document(dateStr)
                    .set(dailyRecord, SetOptions.merge())
                    .await()

                firestore.collection("patients")
                    .document(cleanEmail)
                    .collection("daily_records")
                    .document(dateStr)
                    .set(dailyRecord, SetOptions.merge())
                    .await()

                if (safePat != cleanEmail) {
                    firestore.collection("hospitals")
                        .document(safeHosp)
                        .collection("doctors")
                        .document(safeDoc)
                        .collection("patients")
                        .document(safePat)
                        .collection("daily_records")
                        .document(dateStr)
                        .set(dailyRecord, SetOptions.merge()).await()
                    firestore.collection("patients")
                        .document(safePat)
                        .collection("daily_records")
                        .document(dateStr)
                        .set(dailyRecord, SetOptions.merge()).await()
                }

                // Also sync activity record in both hierarchy and root
                val activityData = hashMapOf<String, Any>(
                    "date" to dateStr,
                    "walkingMinutes" to walkMins,
                    "walkingSeconds" to user.walkingTimeSeconds,
                    "runningMinutes" to runMins,
                    "runningSeconds" to user.joggingTimeSeconds,
                    "sittingMinutes" to sitMins,
                    "sittingSeconds" to user.sittingTimeSeconds,
                    "standingMinutes" to standMins,
                    "standingSeconds" to user.standingTimeSeconds,
                    "totalActiveMinutes" to totalActiveMins,
                    "totalSteps" to user.dailySteps,
                    "distanceKm" to user.distanceKm,
                    "activityCaloriesBurned" to user.activityCalories,
                    "gpaqWeeklyMetMinutes" to user.gpaqMetMinutesPerWeek,
                    "gpaqWhoClassification" to user.gpaqCategory,
                    "gpaqMeetsWho" to user.gpaqMeetsWho,
                    "timestamp" to System.currentTimeMillis()
                )
                hierarchicalPatientRef.collection("activities").document(dateStr)
                    .set(activityData, SetOptions.merge()).await()
                firestore.collection("patients").document(cleanEmail)
                    .collection("activities").document(dateStr)
                    .set(activityData, SetOptions.merge()).await()

                // Clean up any legacy subcollections
                cleanupLegacySubcollections(hierarchicalPatientRef)
                cleanupLegacySubcollections(firestore.collection("patients").document(cleanEmail))

                // If blood sugar logs exist for this date, also sync to sugar_logs/{dateStr} (only entered dates)
                if (bloodSugarLogs.isNotEmpty()) {
                    val validBefore = bloodSugarLogs.map { it.beforeMealMgDl }.filter { it > 0 }
                    val validAfter = bloodSugarLogs.map { it.afterMealMgDl }.filter { it > 0 }
                    val avgBefore = if (validBefore.isNotEmpty()) validBefore.average() else 0.0
                    val avgAfter = if (validAfter.isNotEmpty()) validAfter.average() else 0.0

                    val sugarLogDoc = hashMapOf<String, Any>(
                        "date" to dateStr,
                        "patientEmail" to cleanEmail,
                        "patientName" to user.name,
                        "patientId" to (user.patientId ?: "PAT-${cleanEmail.take(6).uppercase(Locale.ROOT)}"),
                        "hospitalEmail" to hospitalEmail,
                        "doctorEmail" to doctorEmail,
                        "readingsCount" to bloodSugarLogs.size,
                        "averageBeforeMealMgDl" to avgBefore,
                        "averageAfterMealMgDl" to avgAfter,
                        "readings" to bloodSugarLogs.map { b ->
                            hashMapOf<String, Any>(
                                "id" to b.id,
                                "beforeMealMgDl" to b.beforeMealMgDl,
                                "afterMealMgDl" to b.afterMealMgDl,
                                "notes" to b.notes,
                                "formattedTime" to b.formattedTime,
                                "timestamp" to b.timestamp
                            )
                        },
                        "syncedAt" to System.currentTimeMillis()
                    )

                    hierarchicalPatientRef.collection("sugar_logs").document(dateStr)
                        .set(sugarLogDoc, SetOptions.merge()).await()
                    firestore.collection("patients").document(cleanEmail)
                        .collection("sugar_logs").document(dateStr)
                        .set(sugarLogDoc, SetOptions.merge()).await()
                }

                val hospitalMeta = hashMapOf<String, Any>(
                    "hospitalEmail" to hospitalEmail,
                    "hospitalName" to (if (user.hospitalName.isNotEmpty()) user.hospitalName else "Main Health Network"),
                    "lastActive" to System.currentTimeMillis()
                )
                firestore.collection("hospitals").document(safeHosp).set(hospitalMeta, SetOptions.merge()).await()

                val doctorMeta = hashMapOf<String, Any>(
                    "doctorEmail" to doctorEmail,
                    "doctorName" to (if (doctorEmail == "unassigned_doctor") "Unassigned Care Bucket" else (user.connectedDoctorEmail ?: "Doctor")),
                    "clinicSpecialty" to (if (doctorEmail == "unassigned_doctor") "Default Care Intake" else "General Medicine"),
                    "hospitalEmail" to hospitalEmail,
                    "lastActive" to System.currentTimeMillis()
                )
                firestore.collection("hospitals").document(safeHosp)
                    .collection("doctors").document(safeDoc).set(doctorMeta, SetOptions.merge()).await()

                val patientMeta = hashMapOf<String, Any>(
                    "patientEmail" to cleanEmail,
                    "email" to cleanEmail,
                    "patientName" to user.name,
                    "name" to user.name,
                    "patientId" to (user.patientId ?: "PAT-${cleanEmail.take(6).uppercase(Locale.ROOT)}"),
                    "doctorEmail" to doctorEmail,
                    "hospitalEmail" to hospitalEmail,
                    "dailySteps" to user.dailySteps,
                    "distanceKm" to user.distanceKm,
                    "activityCalories" to user.activityCalories,
                    "walkingMinutes" to walkMins,
                    "walkingSeconds" to user.walkingTimeSeconds,
                    "runningMinutes" to runMins,
                    "runningSeconds" to user.joggingTimeSeconds,
                    "sittingMinutes" to sitMins,
                    "sittingSeconds" to user.sittingTimeSeconds,
                    "standingMinutes" to standMins,
                    "standingSeconds" to user.standingTimeSeconds,
                    "totalActiveMinutes" to totalActiveMins,
                    "gpaqMetMinutesPerWeek" to user.gpaqMetMinutesPerWeek,
                    "gpaqMeetsWho" to user.gpaqMeetsWho,
                    "gpaqCategory" to user.gpaqCategory,
                    "gpaqAvgDailyActiveMins" to user.gpaqAvgDailyActiveMins,
                    "gpaqSittingMinutesPerDay" to user.gpaqSittingMinutesPerDay,
                    "gpaqWorkPercent" to user.gpaqWorkPercent,
                    "gpaqTravelPercent" to user.gpaqTravelPercent,
                    "gpaqRecreationPercent" to user.gpaqRecreationPercent,
                    "gpaqDidVigorous" to user.gpaqDidVigorous,
                    "lastGpaqTimestamp" to user.lastGpaqTimestamp,
                    "latestWaistCm" to user.latestWaistCm,
                    "lastWaistTimestamp" to user.lastWaistTimestamp,
                    "waterIntakeMl" to user.waterIntakeMl,
                    "caloriesConsumed" to user.caloriesConsumed,
                    "mealsLoggedCount" to foodLogs.size,
                    "lastActive" to System.currentTimeMillis(),
                    "lastSyncedAt" to System.currentTimeMillis()
                )
                hierarchicalPatientRef.set(patientMeta, SetOptions.merge()).await()
                firestore.collection("patients").document(cleanEmail).set(patientMeta, SetOptions.merge()).await()
                if (safePat != cleanEmail) {
                    firestore.collection("patients").document(safePat).set(patientMeta, SetOptions.merge()).await()
                }
                firestore.collection("users").document(cleanEmail).set(patientMeta, SetOptions.merge()).await()

                Log.d(TAG, "Successfully written single daily summary to Firestore for $patientEmail on $dateStr")
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(true, "Daily summary written successfully for $dateStr")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error writing daily summary to Firestore: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    onComplete?.invoke(false, e.message ?: "Firestore error")
                }
            }
        }
    }

    /**
     * SUPER ADMIN: Fetches date range records, creates a complete ZIP archive with:
     * - Summary_All_Days.csv
     * - daily_details/ (JSON files)
     * - Patient_Doctor_Info.txt
     */
    fun exportDateRangeZip(
        context: Context,
        hospitalEmail: String?,
        doctorEmail: String?,
        patientEmail: String?,
        startDate: String,
        endDate: String,
        onProgress: (String) -> Unit,
        onComplete: (File?, String?) -> Unit
    ) {
        scope.launch {
            try {
                withContext(Dispatchers.Main) { onProgress("Fetching date-range records from database...") }

                val db = NutriMonitorApp.database
                val allUsers: List<User> = db.userDao().getAllUsersDirect()
                val targetPatients: List<User> = if (!patientEmail.isNullOrBlank() && patientEmail != "ALL") {
                    allUsers.filter { it.email.equals(patientEmail, ignoreCase = true) }
                } else if (!doctorEmail.isNullOrBlank() && doctorEmail != "ALL") {
                    allUsers.filter { it.role == "PATIENT" && (it.connectedDoctorEmail?.equals(doctorEmail, ignoreCase = true) == true) }
                } else if (!hospitalEmail.isNullOrBlank() && hospitalEmail != "ALL") {
                    allUsers.filter { it.role == "PATIENT" && (it.assignedHospitalEmail?.equals(hospitalEmail, ignoreCase = true) == true) }
                } else {
                    allUsers.filter { it.role == "PATIENT" }
                }

                if (targetPatients.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        onComplete(null, "No matching patients found for the specified filters.")
                    }
                    return@launch
                }

                withContext(Dispatchers.Main) { onProgress("Aggregating ${targetPatients.size} patients from $startDate to $endDate...") }

                val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
                val exportSubDir = File(exportDir, "NutriMonitor_Export_${System.currentTimeMillis()}").apply { mkdirs() }
                val jsonDetailsDir = File(exportSubDir, "daily_details").apply { mkdirs() }

                val csvFile = File(exportSubDir, "Summary_All_Days.csv")
                val csvWriter = BufferedWriter(FileWriter(csvFile))
                
                csvWriter.write("Date,Patient Name,Patient Email,Patient ID,Blood Group,Hospital,Doctor,Total Calories (kcal),Protein (g),Carbs (g),Fats (g),Fiber (g),Water (ml),Total Steps,Distance (km),Active Calories (kcal),GPAQ Weekly MET-Minutes,WHO GPAQ Classification,Daily Sitting (mins),Fasting Blood Sugar (mg/dL),Post-Meal Blood Sugar (mg/dL),Weight (kg),Height (cm),Waist Circumference (cm),Meals Count\n")

                val datesList = getDatesBetween(startDate, endDate)
                var totalRecordsExported = 0

                val todayDateString = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

                for (patient in targetPatients) {
                    val allFoodLogs: List<FoodLog> = db.foodLogDao().getLogsForPatientDirect(patient.email)
                    val allBloodSugar: List<BloodSugarLog> = db.bloodSugarDao().getLogsForPatientDirect(patient.email)
                    val allActivitySessions: List<ActivitySession> = db.activitySessionDao().getActivitySessionsForPatientDirect(patient.email)
                    val allWaistLogs: List<WaistCircumferenceLog> = db.waistCircumferenceDao().getLogsForPatientDirect(patient.email)

                    for (dateStr in datesList) {
                        val isToday = (dateStr == todayDateString)

                        val dayFood = allFoodLogs.filter { it.formattedDate == dateStr }
                        val dayBlood = allBloodSugar.filter {
                            val d = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
                            d == dateStr
                        }
                        val daySessions = allActivitySessions.filter {
                            val d = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(it.timestamp))
                            d == dateStr
                        }

                        val cal = dayFood.sumOf { it.calories }
                        val protein = dayFood.sumOf { it.protein }
                        val carbs = dayFood.sumOf { it.carbs }
                        val fat = dayFood.sumOf { it.fat }
                        val fiber = dayFood.sumOf { it.fiber }

                        val fastingSugar = dayBlood.firstOrNull { it.beforeMealMgDl > 0 }?.beforeMealMgDl?.toString() ?: "N/A"
                        val postSugar = dayBlood.firstOrNull { it.afterMealMgDl > 0 }?.afterMealMgDl?.toString() ?: "N/A"

                        val hospDisplay = if (patient.hospitalName.isNotEmpty()) patient.hospitalName else (patient.assignedHospitalEmail ?: "Main Health Network")

                        // Date-isolated activity tracking (steps/distance/calories) + GPAQ MET
                        val daySteps: Int
                        val dayDistance: Double
                        val dayActiveCalories: Int
                        val dayWater: Int

                        if (daySessions.isNotEmpty()) {
                            daySteps = daySessions.sumOf { it.steps }
                            dayDistance = daySessions.sumOf { it.distanceKm }
                            dayActiveCalories = daySessions.sumOf { it.caloriesBurned }
                            dayWater = if (isToday) patient.waterIntakeMl else 0
                        } else if (isToday) {
                            daySteps = patient.dailySteps
                            dayDistance = patient.distanceKm
                            dayActiveCalories = patient.activityCalories
                            dayWater = patient.waterIntakeMl
                        } else {
                            daySteps = 0
                            dayDistance = 0.0
                            dayActiveCalories = 0
                            dayWater = 0
                        }

                        val gpaqWeeklyMetMins = patient.gpaqMetMinutesPerWeek
                        val gpaqCategory = patient.gpaqCategory
                        val gpaqSittingMins = patient.gpaqSittingMinutesPerDay
                        val dateWeekKey = try {
                            val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateStr)
                            if (parsed != null) WaistCircumferenceHelper.getWeekKey(parsed.time) else ""
                        } catch (_: Exception) { "" }
                        val waistValueCm = allWaistLogs.firstOrNull { it.date == dateStr }?.waistCm
                            ?: allWaistLogs.firstOrNull { it.weekKey == dateWeekKey }?.waistCm
                            ?: (if (patient.latestWaistCm > 0.0) patient.latestWaistCm else null)
                        val waistCsvStr = if (waistValueCm != null) String.format(Locale.US, "%.1f", waistValueCm) else "N/A"

                        val line = listOf(
                            escapeCsv(dateStr),
                            escapeCsv(patient.name),
                            escapeCsv(patient.email),
                            escapeCsv(patient.patientId ?: "PAT-${patient.email.take(6).uppercase(Locale.ROOT)}"),
                            escapeCsv(patient.bloodGroup ?: "N/A"),
                            escapeCsv(hospDisplay),
                            escapeCsv(patient.connectedDoctorEmail ?: "Unassigned"),
                            String.format(Locale.US, "%.1f", cal),
                            String.format(Locale.US, "%.1f", protein),
                            String.format(Locale.US, "%.1f", carbs),
                            String.format(Locale.US, "%.1f", fat),
                            String.format(Locale.US, "%.1f", fiber),
                            dayWater.toString(),
                            daySteps.toString(),
                            String.format(Locale.US, "%.2f", dayDistance),
                            dayActiveCalories.toString(),
                            String.format(Locale.US, "%.1f", gpaqWeeklyMetMins),
                            escapeCsv(gpaqCategory),
                            gpaqSittingMins.toString(),
                            escapeCsv(fastingSugar),
                            escapeCsv(postSugar),
                            patient.weightKg.toString(),
                            patient.heightCm.toString(),
                            escapeCsv(waistCsvStr),
                            dayFood.size.toString()
                        ).joinToString(",")

                        csvWriter.write(line + "\n")
                        totalRecordsExported++

                        val dayJson = JSONObject().apply {
                            put("date", dateStr)
                            put("patientEmail", patient.email)
                            put("patientName", patient.name)
                            put("patientId", patient.patientId ?: "PAT-${patient.email.take(6).uppercase(Locale.ROOT)}")
                            put("hospital", patient.assignedHospitalEmail ?: "N/A")
                            put("doctor", patient.connectedDoctorEmail ?: "N/A")
                            put("totalCalories", cal)
                            put("proteinGrams", protein)
                            put("carbsGrams", carbs)
                            put("fatsGrams", fat)
                            put("fiberGrams", fiber)
                            put("waterMl", dayWater)
                            put("dailySteps", daySteps)
                            put("distanceKm", dayDistance)
                            put("activityCalories", dayActiveCalories)
                            put("gpaqWeeklyMetMinutes", gpaqWeeklyMetMins)
                            put("gpaqWhoClassification", gpaqCategory)
                            put("gpaqMeetsWho", patient.gpaqMeetsWho)
                            put("gpaqSittingMinutesPerDay", gpaqSittingMins)
                            put("waistCircumferenceCm", waistValueCm ?: JSONObject.NULL)

                            val mealsArray = JSONArray()
                            dayFood.forEach { f ->
                                val mealObj = JSONObject().apply {
                                    put("mealType", f.mealType)
                                    put("foodName", f.foodName)
                                    put("quantity", f.quantity)
                                    put("unit", f.unit)
                                    put("calories", f.calories)
                                    put("protein", f.protein)
                                    put("carbs", f.carbs)
                                    put("fat", f.fat)
                                    put("fiber", f.fiber)
                                    put("time", f.formattedTime)
                                }
                                mealsArray.put(mealObj)
                            }
                            put("meals", mealsArray)

                            val bloodArray = JSONArray()
                            dayBlood.forEach { b ->
                                val bObj = JSONObject().apply {
                                    put("beforeMealMgDl", b.beforeMealMgDl.toDouble())
                                    put("afterMealMgDl", b.afterMealMgDl.toDouble())
                                    put("notes", b.notes)
                                    put("time", b.formattedTime)
                                }
                                bloodArray.put(bObj)
                            }
                            put("bloodSugarLogs", bloodArray)
                        }

                        val safeEmailPrefix = safeDocId(patient.email).take(15)
                        val jsonFile = File(jsonDetailsDir, "${dateStr}_${safeEmailPrefix}.json")
                        jsonFile.writeText(dayJson.toString(2))
                    }
                }

                csvWriter.flush()
                csvWriter.close()

                val infoFile = File(exportSubDir, "Patient_Doctor_Info.txt")
                val infoText = StringBuilder().apply {
                    appendLine("=================================================================")
                    appendLine("       NUTRIMONITOR ENTERPRISE HEALTHCARE AUDIT ARCHIVE          ")
                    appendLine("=================================================================")
                    appendLine("Export Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}")
                    appendLine("Date Filter Range: $startDate to $endDate")
                    appendLine("Hospital Filter: ${hospitalEmail ?: "ALL"}")
                    appendLine("Doctor Filter: ${doctorEmail ?: "ALL"}")
                    appendLine("Patient Filter: ${patientEmail ?: "ALL"}")
                    appendLine("Total Patients Included: ${targetPatients.size}")
                    appendLine("Total Daily Records: $totalRecordsExported")
                    appendLine("-----------------------------------------------------------------")
                    appendLine("PATIENT DETAILS:")
                    targetPatients.forEachIndexed { i, p ->
                        appendLine("${i + 1}. ${p.name} (${p.email}) | Doctor: ${p.connectedDoctorEmail ?: "N/A"} | Hospital: ${p.assignedHospitalEmail ?: "N/A"}")
                    }
                    appendLine("=================================================================")
                }.toString()
                infoFile.writeText(infoText)

                withContext(Dispatchers.Main) { onProgress("Compressing files into ZIP archive...") }

                val zipFileName = "NutriMonitor_Export_${startDate}_to_${endDate}.zip"
                val zipFile = File(exportDir, zipFileName)
                if (zipFile.exists()) zipFile.delete()

                ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                    zipFolderRecursive(exportSubDir, exportSubDir, zos)
                }

                exportSubDir.deleteRecursively()

                withContext(Dispatchers.Main) {
                    onProgress("Export completed!")
                    onComplete(zipFile, null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error generating ZIP export: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    onComplete(null, e.message ?: "Failed to generate ZIP archive")
                }
            }
        }
    }

    private fun zipFolderRecursive(rootDir: File, currentFile: File, zos: ZipOutputStream) {
        val files = currentFile.listFiles() ?: return
        val buffer = ByteArray(4096)
        for (file in files) {
            if (file.isDirectory) {
                zipFolderRecursive(rootDir, file, zos)
            } else {
                val relativePath = rootDir.toURI().relativize(file.toURI()).path
                val entry = ZipEntry(relativePath)
                zos.putNextEntry(entry)
                FileInputStream(file).use { fis ->
                    var bytesRead: Int
                    while (fis.read(buffer).also { bytesRead = it } != -1) {
                        zos.write(buffer, 0, bytesRead)
                    }
                }
                zos.closeEntry()
            }
        }
    }

    private fun getDatesBetween(startDateStr: String, endDateStr: String): List<String> {
        val dates = mutableListOf<String>()
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        try {
            val start = sdf.parse(startDateStr) ?: return listOf(startDateStr)
            val end = sdf.parse(endDateStr) ?: return listOf(startDateStr)

            val cal = Calendar.getInstance().apply { time = start }
            val endCal = Calendar.getInstance().apply { time = end }

            while (!cal.after(endCal)) {
                dates.add(sdf.format(cal.time))
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        } catch (e: Exception) {
            dates.add(startDateStr)
        }
        return if (dates.isEmpty()) listOf(startDateStr) else dates
    }

    private fun escapeCsv(text: String): String {
        return if (text.contains(",") || text.contains("\"") || text.contains("\n")) {
            "\"" + text.replace("\"", "\"\"") + "\""
        } else {
            text
        }
    }

    /**
     * Share ZIP archive directly using Android system share intent
     */
    fun shareZipFile(context: Context, zipFile: File) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                zipFile
            )

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "NutriMonitor Health Data Export (${zipFile.name})")
                putExtra(Intent.EXTRA_TEXT, "Attached is the comprehensive NutriMonitor health, nutrition, METs, and activity export archive.")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            context.startActivity(Intent.createChooser(shareIntent, "Save or Share ZIP Archive").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            Log.e(TAG, "Error sharing ZIP file: ${e.message}", e)
        }
    }
}
