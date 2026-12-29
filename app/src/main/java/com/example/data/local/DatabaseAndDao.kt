package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.model.CallSession
import com.example.data.model.ChatMessage
import com.example.data.model.FoodLog
import com.example.data.model.GpaqAssessment
import com.example.data.model.User
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
    @Query("SELECT * FROM users WHERE email = :email LIMIT 1")
    fun getUser(email: String): Flow<User?>

    @Query("SELECT * FROM users WHERE email = :email LIMIT 1")
    suspend fun getUserDirect(email: String): User?

    @Query("SELECT * FROM users")
    suspend fun getAllUsersDirect(): List<User>

    @Query("SELECT * FROM users WHERE (UPPER(role) = 'DOCTOR' OR (clinicSpecialty IS NOT NULL AND clinicSpecialty != '')) AND UPPER(role) NOT IN ('ADMIN', 'SUPER_ADMIN', 'HOSPITAL') AND LOWER(email) NOT IN ('kthvthvinay@gmail.com', 'uditsatija2018@gmail.com')")
    fun getAllDoctors(): Flow<List<User>>

    @Query("SELECT * FROM users WHERE (UPPER(role) = 'HOSPITAL' OR (hospitalType IS NOT NULL AND hospitalType != '') OR (licenseNumber IS NOT NULL AND licenseNumber != '')) AND UPPER(role) NOT IN ('ADMIN', 'SUPER_ADMIN', 'DOCTOR') AND LOWER(email) NOT IN ('kthvthvinay@gmail.com', 'uditsatija2018@gmail.com')")
    fun getAllHospitals(): Flow<List<User>>

    @Query("UPDATE users SET isOnline = :isOnline WHERE email = :email")
    suspend fun updateOnlineStatus(email: String, isOnline: Boolean)


    @Query("SELECT * FROM users WHERE UPPER(role) = 'PATIENT' AND UPPER(role) NOT IN ('DOCTOR', 'HOSPITAL', 'ADMIN', 'SUPER_ADMIN') AND LOWER(email) NOT IN ('kthvthvinay@gmail.com', 'uditsatija2018@gmail.com') AND (clinicSpecialty IS NULL OR clinicSpecialty = '') AND (hospitalType IS NULL OR hospitalType = '') AND (licenseNumber IS NULL OR licenseNumber = '')")
    fun getAllPatients(): Flow<List<User>>

    @Query("SELECT * FROM users WHERE (UPPER(role) = 'DOCTOR' OR (clinicSpecialty IS NOT NULL AND clinicSpecialty != '')) AND UPPER(role) NOT IN ('ADMIN', 'SUPER_ADMIN', 'HOSPITAL') AND LOWER(email) NOT IN ('kthvthvinay@gmail.com', 'uditsatija2018@gmail.com')")
    suspend fun getAllDoctorsDirect(): List<User>

    @Query("SELECT * FROM users WHERE UPPER(role) = 'PATIENT' AND UPPER(role) NOT IN ('DOCTOR', 'HOSPITAL', 'ADMIN', 'SUPER_ADMIN') AND LOWER(email) NOT IN ('kthvthvinay@gmail.com', 'uditsatija2018@gmail.com') AND (clinicSpecialty IS NULL OR clinicSpecialty = '') AND (hospitalType IS NULL OR hospitalType = '') AND (licenseNumber IS NULL OR licenseNumber = '')")
    suspend fun getAllPatientsDirect(): List<User>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUser(user: User)

    @Update
    suspend fun updateUser(user: User)

    @Query("DELETE FROM users WHERE email = :email")
    suspend fun deleteUser(email: String)

    @Query("SELECT * FROM users WHERE role = 'ADMIN'")
    suspend fun getAllAdminsDirect(): List<User>

    @Query("DELETE FROM users WHERE role = 'ADMIN'")
    suspend fun deleteAllAdmins()

    @Query("DELETE FROM users WHERE role != 'ADMIN'")
    suspend fun deleteAllNonAdminUsers()
}

@Dao
interface FoodLogDao {
    @Query("SELECT * FROM food_logs WHERE patientEmail = :email ORDER BY timestamp DESC")
    fun getLogsForPatient(email: String): Flow<List<FoodLog>>

    @Query("SELECT * FROM food_logs WHERE patientEmail = :email ORDER BY timestamp DESC")
    suspend fun getLogsForPatientDirect(email: String): List<FoodLog>

    @Query("SELECT * FROM food_logs ORDER BY timestamp DESC")
    fun getAllLogs(): Flow<List<FoodLog>>

    @Query("SELECT * FROM food_logs")
    suspend fun getAllLogsDirect(): List<FoodLog>

    @Query("SELECT * FROM food_logs WHERE isSynced = 0 ORDER BY timestamp ASC")
    suspend fun getUnsyncedLogs(): List<FoodLog>

    @Query("UPDATE food_logs SET isSynced = 1 WHERE id = :id")
    suspend fun markLogAsSynced(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: FoodLog): Long

    @Query("SELECT * FROM food_logs WHERE id = :id LIMIT 1")
    suspend fun getLogById(id: Long): FoodLog?

    @Query("DELETE FROM food_logs WHERE id = :id")
    suspend fun deleteLog(id: Long)

    @Query("DELETE FROM food_logs")
    suspend fun deleteAllFoodLogs()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM chat_messages WHERE (senderEmail = :user1 AND receiverEmail = :user2) OR (senderEmail = :user2 AND receiverEmail = :user1) ORDER BY timestamp ASC")
    fun getChatHistory(user1: String, user2: String): Flow<List<ChatMessage>>

    @Query("SELECT COUNT(*) FROM chat_messages WHERE senderEmail = :sender AND receiverEmail = :receiver AND timestamp = :timestamp AND message = :msg")
    suspend fun messageExists(sender: String, receiver: String, timestamp: Long, msg: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessage)

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAllChatMessages()
}

@Dao
interface CallDao {
    @Query("SELECT * FROM call_sessions")
    fun getAllCalls(): Flow<List<CallSession>>

    @Query("SELECT * FROM call_sessions WHERE doctorEmail = :email OR patientEmail = :email ORDER BY timestamp DESC")
    fun getCallSessionsForUser(email: String): Flow<List<CallSession>>

    @Query("SELECT * FROM call_sessions WHERE id = :id LIMIT 1")
    suspend fun getCallSessionDirect(id: Long): CallSession?

    @Query("SELECT * FROM call_sessions WHERE (doctorEmail = :email OR patientEmail = :email) AND status = 'ACTIVE' LIMIT 1")
    suspend fun getActiveCallForUserDirect(email: String): CallSession?

    @Query("SELECT * FROM call_sessions WHERE doctorEmail = :docEmail AND status = 'REQUESTED' AND id != :exceptId")
    suspend fun getPendingCallRequestsForDoctorDirect(docEmail: String, exceptId: Long): List<CallSession>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCallSession(session: CallSession): Long

    @Update
    suspend fun updateCallSession(session: CallSession)

    @Query("DELETE FROM call_sessions")
    suspend fun deleteAllCallSessions()
}

@Dao
interface AdminRequestDao {
    @Query("SELECT * FROM admin_requests ORDER BY timestamp DESC")
    fun getAllAdminRequests(): Flow<List<com.example.data.model.AdminRequest>>

    @Query("SELECT * FROM admin_requests")
    suspend fun getAllAdminRequestsDirect(): List<com.example.data.model.AdminRequest>

    @Query("SELECT * FROM admin_requests WHERE id = :id")
    suspend fun getAdminRequestDirect(id: Long): com.example.data.model.AdminRequest?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAdminRequest(request: com.example.data.model.AdminRequest)

    @Query("UPDATE admin_requests SET status = :status WHERE id = :id")
    suspend fun updateRequestStatus(id: Long, status: String)

    @Query("DELETE FROM admin_requests WHERE id = :id")
    suspend fun deleteAdminRequest(id: Long)

    @Query("DELETE FROM admin_requests")
    suspend fun deleteAllAdminRequests()
}

@Dao
interface ActivitySessionDao {
    @Query("SELECT * FROM activity_sessions")
    fun getAllActivitySessions(): kotlinx.coroutines.flow.Flow<List<com.example.data.model.ActivitySession>>
    @Query("SELECT * FROM activity_sessions ORDER BY timestamp DESC")
    suspend fun getAllActivitySessionsDirect(): List<com.example.data.model.ActivitySession>

    @Query("SELECT * FROM activity_sessions WHERE patientEmail = :email ORDER BY timestamp DESC")
    suspend fun getActivitySessionsForPatientDirect(email: String): List<com.example.data.model.ActivitySession>

    @Query("SELECT * FROM activity_sessions WHERE patientEmail = :email ORDER BY timestamp DESC")
    fun getActivitySessionsForPatient(email: String): Flow<List<com.example.data.model.ActivitySession>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActivitySession(session: com.example.data.model.ActivitySession)

    @Query("DELETE FROM activity_sessions WHERE patientEmail = :email")
    suspend fun deleteActivitySessionsForPatient(email: String)
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders WHERE patientEmail = :email ORDER BY timestamp DESC")
    fun getRemindersForPatient(email: String): kotlinx.coroutines.flow.Flow<List<com.example.data.model.Reminder>>

    @Query("SELECT * FROM reminders WHERE doctorEmail = :email ORDER BY timestamp DESC")
    fun getRemindersForDoctor(email: String): kotlinx.coroutines.flow.Flow<List<com.example.data.model.Reminder>>

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getReminderDirect(id: Long): com.example.data.model.Reminder?

    @Query("SELECT * FROM reminders ORDER BY timestamp DESC")
    suspend fun getAllRemindersDirect(): List<com.example.data.model.Reminder>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: com.example.data.model.Reminder): Long

    @Query("DELETE FROM reminders")
    suspend fun deleteAllReminders()
}

@Dao
interface NutritionDao {
    @Query("SELECT * FROM nutrition_db")
    fun getAllItems(): Flow<List<com.example.data.model.NutritionItem>>
    @Query("SELECT * FROM nutrition_db")
    suspend fun getAllItemsDirect(): List<com.example.data.model.NutritionItem>
    @Query("SELECT * FROM nutrition_db WHERE name = :name LIMIT 1")
    suspend fun getItemDirect(name: String): com.example.data.model.NutritionItem?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItem(item: com.example.data.model.NutritionItem)
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<com.example.data.model.NutritionItem>)
    @Query("DELETE FROM nutrition_db")
    suspend fun deleteAllItems()
}

@Dao
interface HealthMetricDao {
    @Query("SELECT * FROM health_metrics WHERE patientEmail = :email ORDER BY date DESC")
    fun getMetricsForPatient(email: String): Flow<List<com.example.data.model.HealthMetric>>
    @Query("SELECT * FROM health_metrics WHERE patientEmail = :email ORDER BY date DESC")
    suspend fun getMetricsForPatientDirect(email: String): List<com.example.data.model.HealthMetric>
    @Query("SELECT * FROM health_metrics ORDER BY date DESC")
    suspend fun getAllMetricsDirect(): List<com.example.data.model.HealthMetric>
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMetric(metric: com.example.data.model.HealthMetric): Long
}

@Dao
interface BloodSugarDao {
    @Query("SELECT * FROM blood_sugar_logs WHERE patientEmail = :email ORDER BY timestamp DESC")
    fun getLogsForPatient(email: String): Flow<List<com.example.data.model.BloodSugarLog>>

    @Query("SELECT * FROM blood_sugar_logs WHERE patientEmail = :email ORDER BY timestamp ASC")
    suspend fun getLogsForPatientDirect(email: String): List<com.example.data.model.BloodSugarLog>

    @Query("SELECT * FROM blood_sugar_logs ORDER BY timestamp DESC")
    fun getAllLogs(): Flow<List<com.example.data.model.BloodSugarLog>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: com.example.data.model.BloodSugarLog): Long

    @Delete
    suspend fun deleteLog(log: com.example.data.model.BloodSugarLog)
}

@Dao
interface GpaqAssessmentDao {
    @Query("SELECT * FROM gpaq_assessments ORDER BY timestamp DESC")
    fun getAllAssessments(): Flow<List<GpaqAssessment>>

    @Query("SELECT * FROM gpaq_assessments WHERE patientEmail = :email ORDER BY timestamp DESC")
    fun getAssessmentsForPatient(email: String): Flow<List<GpaqAssessment>>

    @Query("SELECT * FROM gpaq_assessments WHERE patientEmail = :email ORDER BY timestamp DESC")
    suspend fun getAssessmentsForPatientDirect(email: String): List<GpaqAssessment>

    @Query("SELECT * FROM gpaq_assessments WHERE patientEmail = :email ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestAssessmentForPatientDirect(email: String): GpaqAssessment?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAssessment(assessment: GpaqAssessment): Long

    @Query("DELETE FROM gpaq_assessments WHERE patientEmail = :email")
    suspend fun deleteAssessmentsForPatient(email: String)
}

@Dao
interface WaistCircumferenceDao {
    @Query("SELECT * FROM waist_circumference_logs ORDER BY timestamp DESC")
    fun getAllLogs(): Flow<List<com.example.data.model.WaistCircumferenceLog>>

    @Query("SELECT * FROM waist_circumference_logs WHERE patientEmail = :email ORDER BY timestamp DESC")
    fun getLogsForPatient(email: String): Flow<List<com.example.data.model.WaistCircumferenceLog>>

    @Query("SELECT * FROM waist_circumference_logs WHERE patientEmail = :email ORDER BY timestamp DESC")
    suspend fun getLogsForPatientDirect(email: String): List<com.example.data.model.WaistCircumferenceLog>

    @Query("SELECT * FROM waist_circumference_logs WHERE patientEmail = :email AND weekKey = :weekKey LIMIT 1")
    suspend fun getLogForWeek(email: String, weekKey: String): com.example.data.model.WaistCircumferenceLog?

    @Query("SELECT * FROM waist_circumference_logs WHERE patientEmail = :email ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestLogForPatient(email: String): com.example.data.model.WaistCircumferenceLog?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateLog(log: com.example.data.model.WaistCircumferenceLog): Long

    @Query("DELETE FROM waist_circumference_logs WHERE patientEmail = :email")
    suspend fun deleteLogsForPatient(email: String)
}

@Database(entities = [User::class, FoodLog::class, ChatMessage::class, CallSession::class, com.example.data.model.AdminRequest::class, com.example.data.model.ActivitySession::class, com.example.data.model.Reminder::class, com.example.data.model.NutritionItem::class, com.example.data.model.HealthMetric::class, com.example.data.model.BloodSugarLog::class, GpaqAssessment::class, com.example.data.model.WaistCircumferenceLog::class], version = 17, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun foodLogDao(): FoodLogDao
    abstract fun messageDao(): MessageDao
    abstract fun callDao(): CallDao
    abstract fun adminRequestDao(): AdminRequestDao
    abstract fun activitySessionDao(): ActivitySessionDao
    abstract fun reminderDao(): ReminderDao
    abstract fun nutritionDao(): NutritionDao
    abstract fun healthMetricDao(): HealthMetricDao
    abstract fun bloodSugarDao(): BloodSugarDao
    abstract fun gpaqAssessmentDao(): GpaqAssessmentDao
    abstract fun waistCircumferenceDao(): WaistCircumferenceDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `users_new` (
                        `email` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `passwordHash` TEXT NOT NULL,
                        `clinicSpecialty` TEXT NOT NULL,
                        `hospitalName` TEXT NOT NULL,
                        `patientId` TEXT,
                        `bloodGroup` TEXT,
                        `assignedHospitalEmail` TEXT,
                        `registrationDate` INTEGER NOT NULL,
                        `hospitalType` TEXT,
                        `registrationNumber` TEXT,
                        `licenseNumber` TEXT,
                        `address` TEXT,
                        `state` TEXT,
                        `country` TEXT,
                        `pinCode` TEXT,
                        `phoneNumber` TEXT,
                        `website` TEXT,
                        `adminName` TEXT,
                        `adminPhone` TEXT,
                        `languagePref` TEXT NOT NULL,
                        `approved` INTEGER NOT NULL,
                        `isSuspended` INTEGER NOT NULL,
                        `connectedDoctorEmail` TEXT,
                        `isOnline` INTEGER NOT NULL,
                        `dailySteps` INTEGER NOT NULL,
                        `walkingTimeSeconds` INTEGER NOT NULL,
                        `sittingTimeSeconds` INTEGER NOT NULL,
                        `standingTimeSeconds` INTEGER NOT NULL,
                        `joggingTimeSeconds` INTEGER NOT NULL,
                        `distanceKm` REAL NOT NULL,
                        `activityCalories` INTEGER NOT NULL,
                        `mealsLoggedCount` INTEGER NOT NULL,
                        `caloriesConsumed` INTEGER NOT NULL,
                        `waterIntakeMl` INTEGER NOT NULL,
                        `appointmentsCount` INTEGER NOT NULL,
                        `prescriptionsCount` INTEGER NOT NULL,
                        `consultationHistoryStr` TEXT NOT NULL,
                        `heightCm` REAL NOT NULL,
                        `weightKg` REAL NOT NULL,
                        `lastUpdatedTime` INTEGER NOT NULL,
                        `trackingEnabled` INTEGER NOT NULL,
                        `age` INTEGER NOT NULL,
                        `gender` TEXT NOT NULL,
                        `city` TEXT,
                        `gpaqMetMinutesPerWeek` REAL NOT NULL DEFAULT 0.0,
                        `gpaqMeetsWho` INTEGER NOT NULL DEFAULT 0,
                        `gpaqCategory` TEXT NOT NULL DEFAULT 'Not Assessed',
                        `gpaqAvgDailyActiveMins` REAL NOT NULL DEFAULT 0.0,
                        `gpaqSittingMinutesPerDay` INTEGER NOT NULL DEFAULT 0,
                        `gpaqWorkPercent` REAL NOT NULL DEFAULT 0.0,
                        `gpaqTravelPercent` REAL NOT NULL DEFAULT 0.0,
                        `gpaqRecreationPercent` REAL NOT NULL DEFAULT 0.0,
                        `gpaqDidVigorous` INTEGER NOT NULL DEFAULT 0,
                        `lastGpaqTimestamp` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`email`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `users_new` (
                        `email`, `name`, `role`, `passwordHash`, `clinicSpecialty`, `hospitalName`,
                        `patientId`, `bloodGroup`, `assignedHospitalEmail`, `registrationDate`,
                        `hospitalType`, `registrationNumber`, `licenseNumber`, `address`, `state`,
                        `country`, `pinCode`, `phoneNumber`, `website`, `adminName`, `adminPhone`,
                        `languagePref`, `approved`, `isSuspended`, `connectedDoctorEmail`, `isOnline`,
                        `dailySteps`, `walkingTimeSeconds`, `sittingTimeSeconds`, `standingTimeSeconds`,
                        `joggingTimeSeconds`, `distanceKm`, `activityCalories`, `mealsLoggedCount`,
                        `caloriesConsumed`, `waterIntakeMl`, `appointmentsCount`, `prescriptionsCount`,
                        `consultationHistoryStr`, `heightCm`, `weightKg`, `lastUpdatedTime`,
                        `trackingEnabled`, `age`, `gender`, `city`
                    )
                    SELECT
                        `email`, `name`, `role`, `passwordHash`, `clinicSpecialty`, `hospitalName`,
                        `patientId`, `bloodGroup`, `assignedHospitalEmail`, `registrationDate`,
                        `hospitalType`, `registrationNumber`, `licenseNumber`, `address`, `state`,
                        `country`, `pinCode`, `phoneNumber`, `website`, `adminName`, `adminPhone`,
                        `languagePref`, `approved`, `isSuspended`, `connectedDoctorEmail`, `isOnline`,
                        `dailySteps`, `walkingTimeSeconds`, `sittingTimeSeconds`, `standingTimeSeconds`,
                        `joggingTimeSeconds`, `distanceKm`, `activityCalories`, `mealsLoggedCount`,
                        `caloriesConsumed`, `waterIntakeMl`, `appointmentsCount`, `prescriptionsCount`,
                        `consultationHistoryStr`, `heightCm`, `weightKg`, `lastUpdatedTime`,
                        `trackingEnabled`, `age`, `gender`, `city`
                    FROM `users`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `users`")
                db.execSQL("ALTER TABLE `users_new` RENAME TO `users`")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `activity_sessions_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `patientEmail` TEXT NOT NULL,
                        `steps` INTEGER NOT NULL,
                        `walkingTimeSeconds` INTEGER NOT NULL,
                        `sittingTimeSeconds` INTEGER NOT NULL,
                        `standingTimeSeconds` INTEGER NOT NULL,
                        `joggingTimeSeconds` INTEGER NOT NULL,
                        `distanceKm` REAL NOT NULL,
                        `caloriesBurned` INTEGER NOT NULL,
                        `timestamp` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `activity_sessions_new` (
                        `id`, `patientEmail`, `steps`, `walkingTimeSeconds`, `sittingTimeSeconds`,
                        `standingTimeSeconds`, `joggingTimeSeconds`, `distanceKm`, `caloriesBurned`, `timestamp`
                    )
                    SELECT
                        `id`, `patientEmail`, `steps`, `walkingTimeSeconds`, `sittingTimeSeconds`,
                        `standingTimeSeconds`, `joggingTimeSeconds`, `distanceKm`, `caloriesBurned`, `timestamp`
                    FROM `activity_sessions`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `activity_sessions`")
                db.execSQL("ALTER TABLE `activity_sessions_new` RENAME TO `activity_sessions`")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `gpaq_assessments` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `patientEmail` TEXT NOT NULL,
                        `p1VigorousWork` INTEGER NOT NULL,
                        `p2VigorousWorkDays` INTEGER NOT NULL,
                        `p3aVigorousWorkHours` INTEGER NOT NULL,
                        `p3bVigorousWorkMinutes` INTEGER NOT NULL,
                        `p4ModerateWork` INTEGER NOT NULL,
                        `p5ModerateWorkDays` INTEGER NOT NULL,
                        `p6aModerateWorkHours` INTEGER NOT NULL,
                        `p6bModerateWorkMinutes` INTEGER NOT NULL,
                        `p7TravelActive` INTEGER NOT NULL,
                        `p8TravelDays` INTEGER NOT NULL,
                        `p9aTravelHours` INTEGER NOT NULL,
                        `p9bTravelMinutes` INTEGER NOT NULL,
                        `p10VigorousRecreation` INTEGER NOT NULL,
                        `p11VigorousRecreationDays` INTEGER NOT NULL,
                        `p12aVigorousRecreationHours` INTEGER NOT NULL,
                        `p12bVigorousRecreationMinutes` INTEGER NOT NULL,
                        `p13ModerateRecreation` INTEGER NOT NULL,
                        `p14ModerateRecreationDays` INTEGER NOT NULL,
                        `p15aModerateRecreationHours` INTEGER NOT NULL,
                        `p15bModerateRecreationMinutes` INTEGER NOT NULL,
                        `p16aSittingHours` INTEGER NOT NULL,
                        `p16bSittingMinutes` INTEGER NOT NULL,
                        `totalWeeklyMetMinutes` REAL NOT NULL,
                        `meetsWhoRecommendations` INTEGER NOT NULL,
                        `whoClassification` TEXT NOT NULL,
                        `totalWeeklyActiveMinutes` INTEGER NOT NULL,
                        `avgDailyActiveMinutes` REAL NOT NULL,
                        `workAvgDailyMinutes` REAL NOT NULL,
                        `travelAvgDailyMinutes` REAL NOT NULL,
                        `recreationAvgDailyMinutes` REAL NOT NULL,
                        `percentWork` REAL NOT NULL,
                        `percentTravel` REAL NOT NULL,
                        `percentRecreation` REAL NOT NULL,
                        `didWorkActivity` INTEGER NOT NULL,
                        `didTravelActivity` INTEGER NOT NULL,
                        `didRecreationActivity` INTEGER NOT NULL,
                        `didVigorousActivity` INTEGER NOT NULL,
                        `sittingMinutesPerDay` INTEGER NOT NULL,
                        `timestamp` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `users` ADD COLUMN `latestWaistCm` REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE `users` ADD COLUMN `lastWaistTimestamp` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `waist_circumference_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `patientEmail` TEXT NOT NULL,
                        `doctorEmail` TEXT NOT NULL,
                        `waistCm` REAL NOT NULL,
                        `date` TEXT NOT NULL,
                        `weekKey` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_waist_circumference_logs_patientEmail_weekKey` ON `waist_circumference_logs` (`patientEmail`, `weekKey`)"
                )
            }
        }

        fun getInstance(context: android.content.Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "nutrimonitor_db"
                )
                .addMigrations(MIGRATION_15_16, MIGRATION_16_17)
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
