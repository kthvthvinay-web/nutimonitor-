package com.example.data.repository

import com.example.data.local.CallDao
import com.example.data.local.FoodLogDao
import com.example.data.local.MessageDao
import com.example.data.local.UserDao
import com.example.data.model.CallSession
import com.example.data.model.ChatMessage
import com.example.data.model.FoodLog
import com.example.data.model.BloodSugarLog

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.tasks.await
import android.util.Log
import com.example.data.model.User
import kotlinx.coroutines.flow.Flow

class AppRepository(
    private val userDao: UserDao,
    private val foodLogDao: FoodLogDao,
    private val messageDao: MessageDao,
    val callDao: CallDao,
    private val adminRequestDao: com.example.data.local.AdminRequestDao,
    private val activitySessionDao: com.example.data.local.ActivitySessionDao,
    val reminderDao: com.example.data.local.ReminderDao,
    private val nutritionDao: com.example.data.local.NutritionDao,
    private val healthMetricDao: com.example.data.local.HealthMetricDao,
    private val bloodSugarDao: com.example.data.local.BloodSugarDao,
    private val gpaqAssessmentDao: com.example.data.local.GpaqAssessmentDao,
    private val waistCircumferenceDao: com.example.data.local.WaistCircumferenceDao
) {
    private fun getFirebaseDb(): DatabaseReference {
        return try {
            val dbUrl = com.example.BuildConfig.FIREBASE_DB_URL
            if (dbUrl.isNotBlank()) {
                FirebaseDatabase.getInstance(dbUrl).reference
            } else {
                FirebaseDatabase.getInstance("https://nutrimonitor2-default-rtdb.asia-southeast1.firebasedatabase.app").reference
            }
        } catch (e: Exception) {
            try {
                FirebaseDatabase.getInstance().reference
            } catch (ex: Exception) {
                FirebaseDatabase.getInstance("https://nutrimonitor2-default-rtdb.asia-southeast1.firebasedatabase.app").reference
            }
        }
    }
    // AppRepository.kt
    // Nutrition
    fun getAllNutritionItems(): Flow<List<com.example.data.model.NutritionItem>> = nutritionDao.getAllItems()
    suspend fun getNutritionItem(name: String): com.example.data.model.NutritionItem? = nutritionDao.getItemDirect(name)
    suspend fun addNutritionItem(item: com.example.data.model.NutritionItem) { nutritionDao.insertItem(item) }
    // Health Metrics
    fun getHealthMetrics(email: String): Flow<List<com.example.data.model.HealthMetric>> = healthMetricDao.getMetricsForPatient(email)
    suspend fun addHealthMetric(metric: com.example.data.model.HealthMetric) { healthMetricDao.insertMetric(metric) }

    // Blood Sugar Logs
    fun getBloodSugarLogs(email: String): Flow<List<com.example.data.model.BloodSugarLog>> = bloodSugarDao.getLogsForPatient(email)
    fun getAllBloodSugarLogs(): Flow<List<com.example.data.model.BloodSugarLog>> = bloodSugarDao.getAllLogs()
    suspend fun saveBloodSugarLog(log: com.example.data.model.BloodSugarLog) { 
        bloodSugarDao.insertLog(log)
        com.example.util.FirestoreArchiveManager.syncBloodSugarDirectToFirestore(log)
    }

    // Activity Sessions (Steps, Distance, Calories, Timers)
    fun getActivitySessions(email: String): Flow<List<com.example.data.model.ActivitySession>> = activitySessionDao.getActivitySessionsForPatient(email)
    
    suspend fun saveActivitySession(session: com.example.data.model.ActivitySession) {
        activitySessionDao.insertActivitySession(session)
        com.example.util.WebSocketSyncManager.transmitActivitySync(session)
        val patient = userDao.getUserDirect(session.patientEmail)
        if (patient != null) {
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(patient)
            val sessionDate = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(session.timestamp))
            com.example.util.FirestoreArchiveManager.uploadDailySummaryForPatient(patient.email, sessionDate)
        }
    }

    // WHO GPAQ Assessments (METs & Sedentary Behaviour)
    fun getAllGpaqAssessments(): Flow<List<com.example.data.model.GpaqAssessment>> =
        gpaqAssessmentDao.getAllAssessments()

    fun getGpaqAssessments(email: String): Flow<List<com.example.data.model.GpaqAssessment>> =
        gpaqAssessmentDao.getAssessmentsForPatient(email)

    suspend fun saveGpaqAssessment(
        patientEmail: String,
        input: com.example.data.model.GpaqRawInput,
        updateCurrentWeekIfWithinCycle: Boolean = false
    ): com.example.data.model.GpaqEvaluationResult {
        val eval = com.example.data.model.GpaqCalculator.evaluate(input)
        if (!eval.isCleanValid) return eval

        val now = System.currentTimeMillis()
        val latest = gpaqAssessmentDao.getLatestAssessmentForPatientDirect(patientEmail)
        val existingIdToUpdate = if (
            updateCurrentWeekIfWithinCycle &&
            latest != null &&
            !com.example.data.model.GpaqCalculator.isWeeklyCheckInDue(latest.timestamp, now)
        ) {
            latest.id
        } else {
            0L
        }

        val assessment = com.example.data.model.GpaqAssessment(
            id = existingIdToUpdate,
            patientEmail = patientEmail,
            p1VigorousWork = eval.workVigorous.isYes,
            p2VigorousWorkDays = eval.workVigorous.days,
            p3aVigorousWorkHours = eval.workVigorous.cleanedHours,
            p3bVigorousWorkMinutes = eval.workVigorous.cleanedMinutes,
            p4ModerateWork = eval.workModerate.isYes,
            p5ModerateWorkDays = eval.workModerate.days,
            p6aModerateWorkHours = eval.workModerate.cleanedHours,
            p6bModerateWorkMinutes = eval.workModerate.cleanedMinutes,
            p7TravelActive = eval.travel.isYes,
            p8TravelDays = eval.travel.days,
            p9aTravelHours = eval.travel.cleanedHours,
            p9bTravelMinutes = eval.travel.cleanedMinutes,
            p10VigorousRecreation = eval.recVigorous.isYes,
            p11VigorousRecreationDays = eval.recVigorous.days,
            p12aVigorousRecreationHours = eval.recVigorous.cleanedHours,
            p12bVigorousRecreationMinutes = eval.recVigorous.cleanedMinutes,
            p13ModerateRecreation = eval.recModerate.isYes,
            p14ModerateRecreationDays = eval.recModerate.days,
            p15aModerateRecreationHours = eval.recModerate.cleanedHours,
            p15bModerateRecreationMinutes = eval.recModerate.cleanedMinutes,
            p16aSittingHours = eval.sittingCleanedHours,
            p16bSittingMinutes = eval.sittingCleanedMinutes,
            totalWeeklyMetMinutes = eval.totalWeeklyMetMinutes,
            meetsWhoRecommendations = eval.meetsWhoRecommendations,
            whoClassification = eval.whoClassification,
            totalWeeklyActiveMinutes = eval.totalWeeklyActiveMinutes,
            avgDailyActiveMinutes = eval.avgDailyActiveMinutes,
            workAvgDailyMinutes = eval.workAvgDailyMinutes,
            travelAvgDailyMinutes = eval.travelAvgDailyMinutes,
            recreationAvgDailyMinutes = eval.recreationAvgDailyMinutes,
            percentWork = eval.percentWork,
            percentTravel = eval.percentTravel,
            percentRecreation = eval.percentRecreation,
            didWorkActivity = eval.didWorkActivity,
            didTravelActivity = eval.didTravelActivity,
            didRecreationActivity = eval.didRecreationActivity,
            didVigorousActivity = eval.didVigorousActivity,
            sittingMinutesPerDay = eval.sittingMinutesPerDay,
            timestamp = now
        )

        val insertedId = gpaqAssessmentDao.insertAssessment(assessment)
        val savedAssessment = assessment.copy(id = if (existingIdToUpdate != 0L) existingIdToUpdate else insertedId)

        val patient = userDao.getUserDirect(patientEmail)
        if (patient != null) {
            val updatedUser = patient.copy(
                gpaqMetMinutesPerWeek = eval.totalWeeklyMetMinutes,
                gpaqMeetsWho = eval.meetsWhoRecommendations,
                gpaqCategory = eval.whoClassification,
                gpaqAvgDailyActiveMins = eval.avgDailyActiveMinutes,
                gpaqSittingMinutesPerDay = eval.sittingMinutesPerDay,
                gpaqWorkPercent = eval.percentWork,
                gpaqTravelPercent = eval.percentTravel,
                gpaqRecreationPercent = eval.percentRecreation,
                gpaqDidVigorous = eval.didVigorousActivity,
                lastGpaqTimestamp = now,
                lastUpdatedTime = now
            )
            userDao.updateUser(updatedUser)
            com.example.util.WebSocketSyncManager.transmitUserSync(updatedUser)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(updatedUser)
            val todayStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(now))
            com.example.util.FirestoreArchiveManager.uploadDailySummaryForPatient(patient.email, todayStr)
        }
        com.example.util.WebSocketSyncManager.transmitGpaqSync(savedAssessment)
        com.example.util.FirestoreArchiveManager.syncGpaqAssessmentDirectToFirestore(savedAssessment)

        return eval
    }

    // Weekly Waist Circumference (recorded by Doctor in cm)
    fun getAllWaistCircumferenceLogs(): Flow<List<com.example.data.model.WaistCircumferenceLog>> =
        waistCircumferenceDao.getAllLogs()

    fun getWaistCircumferenceLogs(email: String): Flow<List<com.example.data.model.WaistCircumferenceLog>> =
        waistCircumferenceDao.getLogsForPatient(email)

    suspend fun saveWaistCircumferenceLog(
        patientEmail: String,
        doctorEmail: String,
        waistCm: Double,
        notes: String = "",
        timestamp: Long = System.currentTimeMillis()
    ): com.example.data.model.WaistCircumferenceLog {
        val cleanPatientEmail = patientEmail.trim().lowercase(java.util.Locale.ROOT)
        val cleanDoctorEmail = doctorEmail.trim().lowercase(java.util.Locale.ROOT)
        val dateStr = com.example.data.model.WaistCircumferenceHelper.formatDateIso(timestamp)
        val weekKey = com.example.data.model.WaistCircumferenceHelper.getWeekKey(timestamp)

        val existing = waistCircumferenceDao.getLogForWeek(cleanPatientEmail, weekKey)
        val log = com.example.data.model.WaistCircumferenceLog(
            id = existing?.id ?: 0L,
            patientEmail = cleanPatientEmail,
            doctorEmail = cleanDoctorEmail,
            waistCm = Math.round(waistCm * 10.0) / 10.0,
            date = dateStr,
            weekKey = weekKey,
            notes = notes.trim(),
            timestamp = timestamp
        )
        val insertedId = waistCircumferenceDao.insertOrUpdateLog(log)
        val savedLog = log.copy(id = if (existing != null && existing.id != 0L) existing.id else insertedId)

        val patient = userDao.getUserDirect(cleanPatientEmail)
        if (patient != null) {
            val latest = waistCircumferenceDao.getLatestLogForPatient(cleanPatientEmail) ?: savedLog
            val updatedUser = patient.copy(
                latestWaistCm = latest.waistCm,
                lastWaistTimestamp = latest.timestamp,
                lastUpdatedTime = timestamp
            )
            userDao.updateUser(updatedUser)
            com.example.util.WebSocketSyncManager.transmitUserSync(updatedUser)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(updatedUser)
            com.example.util.FirestoreArchiveManager.uploadDailySummaryForPatient(patient.email, dateStr)
        }
        com.example.util.WebSocketSyncManager.transmitWaistSync(savedLog)
        com.example.util.FirestoreArchiveManager.syncWaistLogDirectToFirestore(savedLog)

        return savedLog
    }

    // Check/create admin user and test accounts at start
    suspend fun ensureDefaultAdmin() {
        val defaultAdminEmail = "uditsatija2018@gmail.com"
        val superAdminEmail = "kthvthvinay@gmail.com"
        
        // Ensure both default admin accounts exist locally
        listOf(defaultAdminEmail, superAdminEmail).forEach { adminEmail ->
            val existing = userDao.getUserDirect(adminEmail)
            if (existing == null) {
                userDao.insertUser(
                    User(
                        email = adminEmail,
                        name = if (adminEmail == superAdminEmail) "Super Admin" else "Administrator",
                        role = "ADMIN",
                        passwordHash = "password",
                        approved = true,
                        isSuspended = false
                    )
                )
            } else if (existing.role != "ADMIN" || !existing.approved || existing.isSuspended) {
                userDao.updateUser(existing.copy(role = "ADMIN", approved = true, isSuspended = false))
            }
        }

        val currentAdminEmail = defaultAdminEmail

        val existingHospital = userDao.getUserDirect("abchospital@gmail.com")
        if (existingHospital == null) {
            val defaultHospital = User(
                email = "abchospital@gmail.com",
                name = "ABC Hospital",
                role = "HOSPITAL",
                passwordHash = "password",
                approved = true,
                isSuspended = false
            )
            userDao.insertUser(defaultHospital)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(defaultHospital)
        }

        val existingDoctor = userDao.getUserDirect("doctor@gmail.com")
        if (existingDoctor == null) {
            val defaultDoctor = User(
                email = "doctor@gmail.com",
                name = "Dr. Sharma",
                role = "DOCTOR",
                passwordHash = "password",
                clinicSpecialty = "General Medicine",
                hospitalName = "ABC Hospital",
                assignedHospitalEmail = "abchospital@gmail.com",
                approved = true,
                isSuspended = false
            )
            userDao.insertUser(defaultDoctor)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(defaultDoctor)
        }

        val existingPatient = userDao.getUserDirect("patient@gmail.com")
        if (existingPatient == null) {
            val defaultPatient = User(
                email = "patient@gmail.com",
                name = "Patient A",
                role = "PATIENT",
                passwordHash = "password",
                patientId = "PAT100001",
                bloodGroup = "O+",
                hospitalName = "ABC Hospital",
                assignedHospitalEmail = "abchospital@gmail.com",
                connectedDoctorEmail = "doctor@gmail.com",
                approved = true,
                isSuspended = false,
                heightCm = 170f,
                weightKg = 65f,
                age = 28,
                gender = "Female",
                dailySteps = 0,
                distanceKm = 0.0,
                activityCalories = 0,
                walkingTimeSeconds = 0,
                joggingTimeSeconds = 0,
                sittingTimeSeconds = 0,
                standingTimeSeconds = 0,
                caloriesConsumed = 0,
                waterIntakeMl = 0,
                mealsLoggedCount = 0
            )
            userDao.insertUser(defaultPatient)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(defaultPatient)
        }

        // Seed initial rich food logs if none exist for default patient
        val existingFoods = foodLogDao.getLogsForPatientDirect("patient@gmail.com")
        if (existingFoods.isEmpty()) {
            val now = System.currentTimeMillis()
            val food1 = FoodLog(
                patientEmail = "patient@gmail.com",
                foodName = "Boiled Eggs (2)",
                quantity = 2.0,
                unit = "eggs",
                calories = 155.0,
                protein = 13.0,
                carbs = 1.1,
                fat = 10.6,
                fiber = 0.0,
                mealType = "Breakfast",
                timestamp = now - (6 * 3600 * 1000L)
            )
            val food2 = FoodLog(
                patientEmail = "patient@gmail.com",
                foodName = "Rolled Oatmeal with Almonds",
                quantity = 150.0,
                unit = "grams",
                calories = 340.0,
                protein = 11.5,
                carbs = 54.0,
                fat = 9.2,
                fiber = 7.5,
                mealType = "Breakfast",
                timestamp = now - (5 * 3600 * 1000L)
            )
            val food3 = FoodLog(
                patientEmail = "patient@gmail.com",
                foodName = "Brown Rice & Grilled Chicken Breast",
                quantity = 250.0,
                unit = "grams",
                calories = 520.0,
                protein = 46.0,
                carbs = 58.0,
                fat = 8.5,
                fiber = 4.2,
                mealType = "Lunch",
                timestamp = now - (2 * 3600 * 1000L)
            )
            val food4 = FoodLog(
                patientEmail = "patient@gmail.com",
                foodName = "Greek Yogurt with Mixed Berries",
                quantity = 180.0,
                unit = "grams",
                calories = 185.0,
                protein = 16.0,
                carbs = 18.0,
                fat = 3.5,
                fiber = 3.0,
                mealType = "Snack",
                timestamp = now - (1 * 3600 * 1000L)
            )
            foodLogDao.insertLog(food1)
            foodLogDao.insertLog(food2)
            foodLogDao.insertLog(food3)
            foodLogDao.insertLog(food4)
        }

        // Seed initial blood sugar logs if none exist
        val existingSugar = bloodSugarDao.getLogsForPatientDirect("patient@gmail.com")
        if (existingSugar.isEmpty()) {
            val now = System.currentTimeMillis()
            bloodSugarDao.insertLog(
                BloodSugarLog(
                    patientEmail = "patient@gmail.com",
                    beforeMealMgDl = 95f,
                    afterMealMgDl = 135f,
                    notes = "Fasting & 2hr Post-Breakfast check",
                    timestamp = now - (4 * 3600 * 1000L)
                )
            )
        }

        // Authenticate default admin in Firebase Auth AFTER local seeding completes,
        // then sync full 3-tier hierarchy (Hospitals -> Doctors -> Patients -> Daily Records) and attach listeners.
        try {
            val auth = FirebaseAuth.getInstance()
            val onAuthReady = {
                com.example.util.FirestoreArchiveManager.fetchAndSyncAllAccountsFromFirestore()
                com.example.util.FirestoreArchiveManager.startRealtimeUsersListener()
                com.example.util.FirestoreArchiveManager.syncFullHierarchy(null, null, callerRole = "SYSTEM")
            }
            if (auth.currentUser != null) {
                Log.d("FirebaseAudit", "Firebase Auth session active: ${auth.currentUser?.email}")
                onAuthReady()
            } else {
                auth.signInWithEmailAndPassword(currentAdminEmail, "password")
                    .addOnCompleteListener { signInTask ->
                        if (signInTask.isSuccessful) {
                            Log.d("FirebaseAudit", "Super Admin verified in Firebase Auth: $currentAdminEmail")
                            onAuthReady()
                        } else {
                            val ex = signInTask.exception
                            // New Firebase projects have Email Enumeration Protection ON, which returns
                            // FirebaseAuthInvalidCredentialsException even when the user does not exist yet.
                            // Attempting createUserWithEmailAndPassword safely fails if the email truly exists
                            // with a different password (FirebaseAuthUserCollisionException).
                            if (ex is com.google.firebase.auth.FirebaseAuthInvalidUserException ||
                                ex is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
                            ) {
                                auth.createUserWithEmailAndPassword(currentAdminEmail, "password")
                                    .addOnCompleteListener { task ->
                                        if (task.isSuccessful) {
                                            Log.d("FirebaseAudit", "Created Super Admin in Firebase Auth: $currentAdminEmail")
                                            onAuthReady()
                                        } else {
                                            Log.d("FirebaseAudit", "Firebase Auth create note: ${task.exception?.message}")
                                        }
                                    }
                            } else {
                                Log.d("FirebaseAudit", "Super Admin Auth note: ${ex?.message}")
                            }
                        }
                    }
            }
        } catch (e: Throwable) {
            Log.w("FirebaseAudit", "Firebase Auth init error: ${e.message}")
        }
    }

    // Admin Requests (Doctor support queries)
    fun getAllAdminRequests(): Flow<List<com.example.data.model.AdminRequest>> = adminRequestDao.getAllAdminRequests()
    suspend fun addAdminRequest(request: com.example.data.model.AdminRequest) {
        adminRequestDao.insertAdminRequest(request)
        // Note: the request ID might be auto-generated, so we need to sync it. 
        // For simplicity we'll let it sync with default ID or fetch the latest if it's 0.
        com.example.util.WebSocketSyncManager.transmitAdminRequestSync(request)
    }
    suspend fun updateAdminRequestStatus(id: Long, status: String) {
        adminRequestDao.updateRequestStatus(id, status)
        val request = adminRequestDao.getAdminRequestDirect(id)
        if (request != null) {
            com.example.util.WebSocketSyncManager.transmitAdminRequestSync(request)
        }
    }
    suspend fun deleteAdminRequest(id: Long) {
        adminRequestDao.deleteAdminRequest(id)
        com.example.util.WebSocketSyncManager.transmitAdminRequestDelete(id)
    }


    // Auth methods
    suspend fun login(email: String, passwordHash: String): User? {
        val cleanEmail = email.trim()
        if (cleanEmail.isBlank() || passwordHash.isBlank()) {
            return null
        }
        val cleanLower = cleanEmail.lowercase(java.util.Locale.ROOT)
        val isAdminEmail = cleanLower == "kthvthvinay@gmail.com" || cleanLower == "uditsatija2018@gmail.com"

        var firebaseUid: String? = null
        try {
            val auth = FirebaseAuth.getInstance()
            try {
                val authResult = auth.signInWithEmailAndPassword(cleanEmail, passwordHash).await()
                firebaseUid = authResult.user?.uid
                Log.d("FirebaseAudit", "Firebase Login Success with UID: $firebaseUid")
            } catch (e: Exception) {
                Log.d("FirebaseAudit", "Firebase Sign-In exception: ${e.message}")
                val localUser = userDao.getUserDirect(cleanLower) ?: userDao.getUserDirect(cleanEmail)
                val matchesLocalSeed = (localUser != null && localUser.passwordHash == passwordHash) ||
                    (isAdminEmail && passwordHash == "password")
                if (e is com.google.firebase.auth.FirebaseAuthInvalidUserException ||
                    (matchesLocalSeed && e is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException)
                ) {
                    try {
                        val createResult = auth.createUserWithEmailAndPassword(cleanEmail, passwordHash).await()
                        firebaseUid = createResult.user?.uid
                        Log.d("FirebaseAudit", "Registered in Firebase Auth on login. UID: $firebaseUid")
                    } catch (ce: Exception) {
                        Log.d("FirebaseAudit", "Firebase Auth create on login note: ${ce.message}")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("FirebaseAudit", "Firebase Login Failed: ${e.message}", e)
        }

        if (firebaseUid != null) {
            com.example.util.FirestoreArchiveManager.fetchAndSyncAllAccountsFromFirestore()
            com.example.util.FirestoreArchiveManager.startRealtimeUsersListener()
            com.example.util.FirestoreArchiveManager.syncAllUsersDirectToFirestore()
        }
        
        var user = userDao.getUserDirect(cleanLower)
            ?: userDao.getUserDirect(cleanEmail)

        // If this is an authorized Super Admin and not yet in local database, immediately insert it
        if (user == null && isAdminEmail) {
            val adminUser = User(
                email = cleanLower,
                name = if (cleanLower == "kthvthvinay@gmail.com") "Super Admin" else "Administrator",
                role = "ADMIN",
                passwordHash = passwordHash,
                approved = true,
                isSuspended = false
            )
            userDao.insertUser(adminUser)
            user = adminUser
        }

        // If not found locally on this device, pull the user's profile from Firebase Realtime Database
        if (user == null) {
            try {
                val db = getFirebaseDb()
                
                // Helper lambda to parse user snapshot into User model
                fun parseSnapshotToUser(snapshot: com.google.firebase.database.DataSnapshot?): User? {
                    if (snapshot == null || !snapshot.exists()) return null
                    try {
                        val directUser = snapshot.getValue(User::class.java)
                        if (directUser != null && directUser.email.isNotBlank()) {
                            return directUser
                        }
                    } catch (e: Exception) {
                        Log.d("FirebaseAudit", "Direct User mapping skipped: ${e.message}")
                    }
                    
                    val emailVal = snapshot.child("email").value?.toString() ?: cleanEmail
                    val nameVal = snapshot.child("name").value?.toString() ?: ""
                    val roleVal = snapshot.child("role").value?.toString() ?: "PATIENT"
                    val pwVal = snapshot.child("passwordHash").value?.toString() ?: passwordHash
                    val clinicVal = snapshot.child("clinicSpecialty").value?.toString() ?: ""
                    val hospVal = snapshot.child("hospitalName").value?.toString() ?: ""
                    val approvedVal = when (val a = snapshot.child("approved").value) {
                        is Boolean -> a
                        is String -> a.equals("true", ignoreCase = true)
                        is Number -> a.toInt() == 1
                        else -> roleVal != "PATIENT"
                    }
                    val suspendedVal = when (val s = snapshot.child("isSuspended").value) {
                        is Boolean -> s
                        is String -> s.equals("true", ignoreCase = true)
                        is Number -> s.toInt() == 1
                        else -> false
                    }
                    val connectedDoc = snapshot.child("connectedDoctorEmail").value?.toString()
                    val langPref = snapshot.child("languagePref").value?.toString() ?: "en"
                    val patientIdVal = snapshot.child("patientId").value?.toString()
                    val bloodGroupVal = snapshot.child("bloodGroup").value?.toString()
                    val assignedHosp = snapshot.child("assignedHospitalEmail").value?.toString()
                    val phoneVal = snapshot.child("phoneNumber").value?.toString()
                    val cityVal = snapshot.child("city").value?.toString()

                    return User(
                        email = emailVal,
                        name = nameVal,
                        role = roleVal,
                        passwordHash = pwVal,
                        clinicSpecialty = clinicVal,
                        hospitalName = hospVal,
                        patientId = patientIdVal,
                        bloodGroup = bloodGroupVal,
                        assignedHospitalEmail = assignedHosp,
                        phoneNumber = phoneVal,
                        languagePref = langPref,
                        approved = approvedVal,
                        isSuspended = suspendedVal,
                        connectedDoctorEmail = connectedDoc,
                        city = cityVal
                    )
                }

                // 1. If we have UID from Firebase Auth, check role nodes first
                if (firebaseUid != null) {
                    val userMetaSnap = db.child("users").child(firebaseUid).get().await()
                    val role = userMetaSnap.child("role").value?.toString() ?: ""
                    val collectionName = when (role.uppercase(java.util.Locale.ROOT)) {
                        "PATIENT" -> "patients"
                        "DOCTOR" -> "doctors"
                        "HOSPITAL" -> "hospitals"
                        "ADMIN" -> "admins"
                        else -> null
                    }
                    if (collectionName != null) {
                        val roleSnap = db.child(collectionName).child(firebaseUid).get().await()
                        user = parseSnapshotToUser(roleSnap)
                    }
                    if (user == null) {
                        // Try querying each collection by UID
                        for (node in listOf("patients", "doctors", "hospitals", "admins")) {
                            val snap = db.child(node).child(firebaseUid).get().await()
                            if (snap.exists()) {
                                user = parseSnapshotToUser(snap)
                                if (user != null) break
                            }
                        }
                    }
                }

                // 2. Query by sanitized email key
                if (user == null) {
                    val sanitizedEmail = cleanLower.replace(".", "_")
                    for (node in listOf("admins", "patients", "doctors", "hospitals")) {
                        val snap = db.child(node).child(sanitizedEmail).get().await()
                        if (snap.exists()) {
                            user = parseSnapshotToUser(snap)
                            if (user != null) break
                        }
                    }
                }

                // 3. Query by email as fallback across collections
                if (user == null) {
                    for (node in listOf("patients", "doctors", "hospitals", "admins")) {
                        val snap = db.child(node).orderByChild("email").equalTo(cleanLower).get().await()
                        if (snap.exists()) {
                            for (child in snap.children) {
                                user = parseSnapshotToUser(child)
                                if (user != null) break
                            }
                        }
                        if (user != null) break
                    }
                }

                // 4. If fetched from cloud, insert into local Room DB and notify sync manager
                if (user != null) {
                    Log.d("FirebaseAudit", "Successfully fetched user profile from cloud for ${user.email}. Role: ${user.role}")
                    userDao.insertUser(user)
                    com.example.util.WebSocketSyncManager.transmitUserSync(user)
                }
            } catch (e: Exception) {
                Log.e("FirebaseAudit", "Failed to fetch remote user profile on login: ${e.message}", e)
            }
        }

        // Super admin handling: allow authorized admins
        if (isAdminEmail) {
            val adminUser = (user ?: User(
                email = cleanLower,
                name = if (cleanLower == "kthvthvinay@gmail.com") "Super Admin" else "Administrator",
                role = "ADMIN",
                passwordHash = passwordHash,
                approved = true,
                isSuspended = false
            )).copy(role = "ADMIN", approved = true, isSuspended = false)
            userDao.insertUser(adminUser)
            if (passwordHash == adminUser.passwordHash || passwordHash == "password" || adminUser.passwordHash == "password") {
                return adminUser
            }
        }

        return if (user != null && user.passwordHash == passwordHash) {
            user
        } else {
            null
        }
    }

    suspend fun sendVerificationEmail(email: String, passwordHash: String): Result<Boolean> {
        val cleanEmail = email.trim().lowercase(java.util.Locale.ROOT)
        if (cleanEmail.isBlank() || passwordHash.isBlank()) {
            return Result.failure(IllegalArgumentException("Email and password cannot be empty."))
        }

        // 1. Check if user is ALREADY fully registered in database (i.e. profile was created)
        val existingUser = userDao.getUserDirect(cleanEmail)
        if (existingUser != null) {
            return Result.failure(IllegalStateException("Email is already registered. Please go to the login screen."))
        }

        return try {
            val auth = FirebaseAuth.getInstance()
            var user: FirebaseUser? = null
            
            try {
                // Try signing in first if account was already created during previous verification
                val signInResult = auth.signInWithEmailAndPassword(cleanEmail, passwordHash).await()
                user = signInResult.user
            } catch (signInEx: Exception) {
                try {
                    val result = auth.createUserWithEmailAndPassword(cleanEmail, passwordHash).await()
                    user = result.user
                } catch (createEx: Exception) {
                    val msg = createEx.message?.lowercase(java.util.Locale.ROOT) ?: ""
                    if (msg.contains("already in use") || msg.contains("already exists")) {
                        Log.w("FirebaseAudit", "Account exists with different credentials: ${signInEx.message}")
                        return Result.failure(Exception("Email was previously registered with a different password. Please use your previous password or reset it."))
                    } else {
                        throw createEx
                    }
                }
            }

            if (user != null) {
                user.sendEmailVerification().await()
                Log.d("FirebaseAudit", "Verification email successfully sent/resent to $cleanEmail")
                Result.success(true)
            } else {
                Result.failure(Exception("Failed to initialize verification service for $cleanEmail"))
            }
        } catch (e: Exception) {
            Log.e("FirebaseAudit", "sendVerificationEmail Error: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun checkEmailVerified(email: String, passwordHash: String): Boolean {
        val cleanEmail = email.trim().lowercase(java.util.Locale.ROOT)
        if (cleanEmail.isBlank() || passwordHash.isBlank()) {
            return false
        }
        return try {
            val auth = FirebaseAuth.getInstance()
            var user = auth.currentUser
            if (user == null || user.email?.lowercase(java.util.Locale.ROOT) != cleanEmail) {
                val signInResult = auth.signInWithEmailAndPassword(cleanEmail, passwordHash).await()
                user = signInResult.user
            }
            user?.reload()?.await()
            val isVerified = user?.isEmailVerified ?: false
            Log.d("FirebaseAudit", "Email $cleanEmail verification status: $isVerified")
            isVerified
        } catch (e: Exception) {
            Log.e("FirebaseAudit", "checkEmailVerified Error: ${e.message}", e)
            false
        }
    }

    suspend fun sendPasswordResetEmail(email: String): Result<Boolean> {
        val cleanEmail = email.trim().lowercase(java.util.Locale.ROOT)
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Please enter a valid email address."))
        }
        // Block password reset for Admin account
        val existingUser = userDao.getUserDirect(cleanEmail)
        val prefs = com.example.NutriMonitorApp.instance.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
        val currentAdmin = prefs.getString("current_admin_email", "uditsatija2018@gmail.com")
        if (cleanEmail == currentAdmin || existingUser?.role == "ADMIN") {
            Log.w("SecurityAudit", "Blocked password reset attempt for admin email: $cleanEmail")
            return Result.failure(SecurityException("Admin account password cannot be reset via the public Forgot Password service."))
        }
        return try {
            val auth = FirebaseAuth.getInstance()
            auth.sendPasswordResetEmail(cleanEmail).await()
            Log.d("FirebaseAudit", "Password reset email sent to $cleanEmail")
            Result.success(true)
        } catch (e: Exception) {
            Log.e("FirebaseAudit", "sendPasswordResetEmail Error: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun register(user: User): Boolean {
        val cleanEmail = user.email.trim().lowercase(java.util.Locale.ROOT)
        if (cleanEmail.isBlank() || user.passwordHash.isBlank()) {
            return false
        }
        val prefs = com.example.NutriMonitorApp.instance.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
        val currentAdmin = prefs.getString("current_admin_email", "uditsatija2018@gmail.com")
        // Security check: Block any attempt to register as an ADMIN or overwrite the admin account
        if (user.role.equals("ADMIN", ignoreCase = true) || cleanEmail == currentAdmin || cleanEmail == "kthvthvinay@gmail.com") {
            Log.e("SecurityAudit", "Blocked unauthorized attempt to register Admin account: $cleanEmail")
            return false
        }
        val existingUser = userDao.getUserDirect(cleanEmail)
        if (existingUser != null && existingUser.role == "ADMIN") {
            Log.e("SecurityAudit", "Blocked attempt to overwrite existing Admin account: $cleanEmail")
            return false
        }
        var firebaseUid: String? = null
        try {
            Log.d("FirebaseAudit", "Registration Started for $cleanEmail")
            
            // 1. Firebase Authentication
            val auth = FirebaseAuth.getInstance()
            var firebaseUser = auth.currentUser
            var uid = if (firebaseUser != null && firebaseUser.email?.lowercase(java.util.Locale.ROOT) == cleanEmail) firebaseUser.uid else null

            if (uid == null) {
                try {
                    val signInResult = auth.signInWithEmailAndPassword(cleanEmail, user.passwordHash).await()
                    firebaseUser = signInResult.user
                    uid = firebaseUser?.uid
                } catch (e: Exception) {
                    try {
                        val authResult = auth.createUserWithEmailAndPassword(cleanEmail, user.passwordHash).await()
                        firebaseUser = authResult.user
                        uid = firebaseUser?.uid
                    } catch (ce: Exception) {
                        Log.d("FirebaseAudit", "Firebase Auth registration note: ${ce.message}")
                    }
                }
            }
            
            firebaseUid = uid
            if (uid != null) {
                Log.d("FirebaseAudit", "Firebase Authentication Success. User UID: $uid")
                
                // 2. Realtime Database Write
                Log.d("FirebaseAudit", "Realtime Database Write Started")
                val db = getFirebaseDb()
                
                // Save to users
                val userRoleData = mapOf("uid" to uid, "role" to user.role)
                db.child("users").child(uid).setValue(userRoleData).await()
                
                // Save to specific role collection
                when (user.role) {
                    "PATIENT" -> {
                        db.child("patients").child(uid).setValue(user).await()
                    }
                    "DOCTOR" -> {
                        db.child("doctors").child(uid).setValue(user).await()
                    }
                    "HOSPITAL" -> {
                        db.child("hospitals").child(uid).setValue(user).await()
                    }
                    "ADMIN" -> {
                        db.child("admins").child(uid).setValue(user).await()
                    }
                }
                Log.d("FirebaseAudit", "Realtime Database Write Success. Profile Created.")
            }
        } catch (e: Exception) {
            Log.e("FirebaseAudit", "Registration DB Write Failed: ${e.message}. Proceeding with local registration.", e)
        }
        
        // Also save locally to preserve all existing functionality cleanly
        val existing = userDao.getUserDirect(user.email)
        if (existing != null) return false
        userDao.insertUser(user)
        com.example.util.WebSocketSyncManager.transmitUserSync(user)
        // Instant Cloud Firestore dual-location write on registration (root & 3-tier hierarchy)
        com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(user, firebaseUid)
        return true
    }

    suspend fun updateUser(user: User) {
        userDao.updateUser(user)
        com.example.util.WebSocketSyncManager.transmitUserSync(user)
        com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(user)
    }

    suspend fun userExists(email: String): Boolean {
        return userDao.getUserDirect(email) != null
    }

    // Admin methods
    fun getAllDoctors(): Flow<List<User>> = userDao.getAllDoctors()
    fun getAllHospitals(): Flow<List<User>> = userDao.getAllHospitals()

    fun getAllPatients(): Flow<List<User>> = userDao.getAllPatients()
    
    suspend fun getAllDoctorsDirect(): List<User> = userDao.getAllDoctorsDirect()
    suspend fun getAllPatientsDirect(): List<User> = userDao.getAllPatientsDirect()
    
    suspend fun updateDoctorStatus(email: String, approved: Boolean, isSuspended: Boolean) {
        val doctor = userDao.getUserDirect(email)
        if (doctor != null) {
            val updated = doctor.copy(approved = approved, isSuspended = isSuspended)
            userDao.insertUser(updated)
            com.example.util.WebSocketSyncManager.transmitUserSync(updated)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(updated)
        }
    }

    suspend fun deleteUser(email: String) {
        userDao.deleteUser(email)
        com.example.util.WebSocketSyncManager.transmitUserSync(User(email, "Deleted", "UNKNOWN", "", approved=false, isSuspended=true)) // Minimal payload to sync deletion conceptually
    }

    suspend fun removeUser(email: String) {
        userDao.deleteUser(email)
        com.example.util.WebSocketSyncManager.transmitUserDelete(email)
    }

    suspend fun updateUserOnlineStatus(email: String, isOnline: Boolean) {
        userDao.updateOnlineStatus(email, isOnline)
    }
    suspend fun clearAllRegisteredAccounts() {
        userDao.deleteAllNonAdminUsers()
        foodLogDao.deleteAllFoodLogs()
        messageDao.deleteAllChatMessages()
        callDao.deleteAllCallSessions()
        adminRequestDao.deleteAllAdminRequests()
    }

    // Patient connection
    suspend fun connectPatientToDoctor(patientEmail: String, doctorEmail: String) {
        val patient = userDao.getUserDirect(patientEmail)
        if (patient != null) {
            val updated = patient.copy(connectedDoctorEmail = doctorEmail)
            userDao.insertUser(updated)
            com.example.util.WebSocketSyncManager.transmitUserSync(updated)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(updated)
        }
    }

    // Food logs
    fun getLogsForPatient(email: String): Flow<List<FoodLog>> = foodLogDao.getLogsForPatient(email)
    suspend fun getLogsForPatientDirect(email: String): List<FoodLog> = foodLogDao.getLogsForPatientDirect(email)
    fun getAllLogs(): Flow<List<FoodLog>> = foodLogDao.getAllLogs()

    suspend fun addLog(log: FoodLog): Long {
        val insertedId = foodLogDao.insertLog(log)
        val savedLog = if (log.id == 0L) log.copy(id = insertedId) else log
        com.example.util.WebSocketSyncManager.transmitFoodSync(savedLog)
        com.example.util.FirestoreArchiveManager.syncFoodLogDirectToFirestore(savedLog)
        return insertedId
    }

    suspend fun syncPendingFoodLogs() {
        val unsynced = foodLogDao.getUnsyncedLogs()
        for (log in unsynced) {
            com.example.util.WebSocketSyncManager.transmitFoodSync(log)
        }
    }

    suspend fun getFoodLogById(id: Long): FoodLog? = foodLogDao.getLogById(id)

    suspend fun removeLog(id: Long) {
        val log = foodLogDao.getLogById(id)
        foodLogDao.deleteLog(id)
        com.example.util.WebSocketSyncManager.transmitFoodDelete(id)
        if (log != null) {
            com.example.util.FirestoreArchiveManager.deleteFoodLogDirectFromFirestore(log)
        }
    }

    // Chat
    fun getChatHistory(user1: String, user2: String): Flow<List<ChatMessage>> = messageDao.getChatHistory(user1, user2)
    suspend fun sendMessage(message: ChatMessage) {
        if (messageDao.messageExists(message.senderEmail, message.receiverEmail, message.timestamp, message.message) == 0) {
            messageDao.insertMessage(message)
        }
    }

    // Calls
    fun getAllCalls(): Flow<List<CallSession>> = callDao.getAllCalls()
    fun getAllActivitySessions(): Flow<List<com.example.data.model.ActivitySession>> = activitySessionDao.getAllActivitySessions()

    fun getCallSessions(email: String): Flow<List<CallSession>> = callDao.getCallSessionsForUser(email)
    suspend fun requestCall(doctorEmail: String, patientEmail: String, requestedBy: String, roomName: String, explicitId: Long = 0L, status: String = "REQUESTED"): Long {
        val session = CallSession(
            id = explicitId,
            doctorEmail = doctorEmail,
            patientEmail = patientEmail,
            status = status,
            requestedBy = requestedBy,
            roomName = roomName
        )
        return callDao.insertCallSession(session)
    }

    // Reminders
    fun getRemindersForPatient(email: String): Flow<List<com.example.data.model.Reminder>> = reminderDao.getRemindersForPatient(email)
    fun getRemindersForDoctor(email: String): Flow<List<com.example.data.model.Reminder>> = reminderDao.getRemindersForDoctor(email)

    suspend fun sendReminder(doctorEmail: String, patientEmail: String, message: String) {
        val reminder = com.example.data.model.Reminder(
            doctorEmail = doctorEmail,
            patientEmail = patientEmail,
            message = message
        )
        val id = reminderDao.insertReminder(reminder)
        val saved = reminder.copy(id = id)
        com.example.util.WebSocketSyncManager.transmitReminder(saved)
    }

    suspend fun getUserDirect(email: String): User? = userDao.getUserDirect(email)

    suspend fun getActiveCallForUserDirect(email: String): CallSession? = callDao.getActiveCallForUserDirect(email)

    suspend fun getPendingCallRequestsForDoctorDirect(docEmail: String, exceptId: Long): List<CallSession> = callDao.getPendingCallRequestsForDoctorDirect(docEmail, exceptId)

    suspend fun updateCallStatus(sessionId: Long, status: String) {
        val session = callDao.getCallSessionDirect(sessionId)
        if (session != null) {
            callDao.insertCallSession(session.copy(status = status))
        }
    }

    // Admin password change helper
    suspend fun updateUserPassword(email: String, newPasswordHash: String): Boolean {
        val user = userDao.getUserDirect(email) ?: return false
        val updated = user.copy(passwordHash = newPasswordHash)
        userDao.insertUser(updated)
        com.example.util.WebSocketSyncManager.transmitUserSync(updated)
        return true
    }

    // Transfer admin access helper
    suspend fun transferAdminAccess(oldEmail: String, newEmail: String, newPasswordHash: String): Boolean {
        val oldMailLower = oldEmail.trim().lowercase(java.util.Locale.ROOT)
        val newMailLower = newEmail.trim().lowercase(java.util.Locale.ROOT)
        
        // Remove old admin account and all prior admin accounts completely
        userDao.deleteUser(oldMailLower)
        userDao.deleteUser(oldEmail.trim())
        userDao.deleteAllAdmins()
        
        com.example.util.WebSocketSyncManager.transmitUserDelete(oldMailLower)
        if (oldEmail.trim() != oldMailLower) {
            com.example.util.WebSocketSyncManager.transmitUserDelete(oldEmail.trim())
        }

        val newAdmin = User(
            email = newMailLower,
            name = "Super Admin",
            role = "ADMIN",
            passwordHash = newPasswordHash,
            approved = true,
            isSuspended = false
        )
        userDao.insertUser(newAdmin)
        com.example.util.WebSocketSyncManager.transmitUserSync(newAdmin)

        // Sync admin change to Firebase Realtime Database and Auth so other devices immediately reflect it
        try {
            val db = getFirebaseDb()
            val adminNode = db.child("admins")
            
            // Delete old admin from Firebase
            adminNode.child(oldMailLower.replace(".", "_")).removeValue()
            if (oldEmail.trim() != oldMailLower) {
                adminNode.child(oldEmail.trim().replace(".", "_")).removeValue()
            }
            
            // Set new active admin in Firebase
            val sanitizedNewKey = newMailLower.replace(".", "_")
            adminNode.child(sanitizedNewKey).setValue(newAdmin)
            
            // Set global active super admin pointer in Firebase
            db.child("system_config").child("active_super_admin").setValue(
                mapOf(
                    "email" to newMailLower,
                    "passwordHash" to newPasswordHash,
                    "transferredAt" to com.google.firebase.Timestamp.now().seconds
                )
            )

            // Register or update in Firebase Auth
            val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
            auth.signInWithEmailAndPassword(newMailLower, newPasswordHash)
                .addOnFailureListener { signInEx ->
                    if (signInEx is com.google.firebase.auth.FirebaseAuthInvalidUserException) {
                        auth.createUserWithEmailAndPassword(newMailLower, newPasswordHash)
                            .addOnFailureListener {
                                // Handled
                            }
                    }
                }
        } catch (e: Throwable) {
            Log.w("AppRepository", "Firebase cloud sync for admin transfer: ${e.message}")
        }

        // Persist admin transfer state locally
        val prefs = com.example.NutriMonitorApp.instance.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("admin_access_transferred", true)
            .putString("current_admin_email", newMailLower)
            .apply()

        return true
    }

    // Flow selector helper
    fun getUserFlow(email: String): Flow<User?> = userDao.getUser(email)

    // Doctor status updates
    suspend fun updateDoctorOnlineStatus(email: String, isOnline: Boolean) {
        val doctor = userDao.getUserDirect(email)
        if (doctor != null) {
            val updated = doctor.copy(isOnline = isOnline)
            userDao.insertUser(updated)
            com.example.util.WebSocketSyncManager.transmitUserSync(updated)
            com.example.util.FirestoreArchiveManager.syncUserDirectToFirestore(updated)
        }
    }
}
