package com.example.util

import android.util.Log
import android.content.Context
import com.example.NutriMonitorApp
import com.example.data.model.ChatMessage
import com.example.data.model.CallSession
import com.example.data.model.User
import com.example.data.model.FoodLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import java.util.*
import org.json.JSONObject

object WebSocketSyncManager {
    private const val TAG = "WebSocketSyncManager"

    // Backing flows for platform/dialog compatibility (can be read by any composable)
    private val _syncMode = MutableStateFlow("CLOUD")
    val syncMode: StateFlow<String> = _syncMode.asStateFlow()

    private val _cloudWorkspaceKey = MutableStateFlow("global_practice")
    val cloudWorkspaceKey: StateFlow<String> = _cloudWorkspaceKey.asStateFlow()

    private val _syncServerIp = MutableStateFlow("127.0.0.1")
    val syncServerIp: StateFlow<String> = _syncServerIp.asStateFlow()

    private val _syncServerPort = MutableStateFlow(8085)
    val syncServerPort: StateFlow<Int> = _syncServerPort.asStateFlow()

    private val _serverRunning = MutableStateFlow(false)
    val serverRunning: StateFlow<Boolean> = _serverRunning.asStateFlow()

    // Real client states
    private val _clientConnected = MutableStateFlow(false)
    val clientConnected: StateFlow<Boolean> = _clientConnected.asStateFlow()

    private val _connectionError = MutableStateFlow<String?>(null)
    val connectionError: StateFlow<String?> = _connectionError.asStateFlow()

    private val _webRtcSignals = kotlinx.coroutines.flow.MutableSharedFlow<org.json.JSONObject>(replay = 50, extraBufferCapacity = 50)
    val webRtcSignals: kotlinx.coroutines.flow.SharedFlow<org.json.JSONObject> = _webRtcSignals

    private val _typingUsers = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val typingUsers: StateFlow<Map<String, Boolean>> = _typingUsers.asStateFlow()

    private var clientScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Firebase references
    @Volatile private var isFirebaseInitialized = false
    private var syncRef: DatabaseReference? = null
    private var connectedRef: DatabaseReference? = null
    private var connectedListener: ValueEventListener? = null
    private var messagesListener: ChildEventListener? = null
    @Volatile private var currentActiveUserEmail: String? = null
    private val clientInstanceId = UUID.randomUUID().toString()
    @Volatile private var isClientConnectingFlag = false
    @Volatile private var reconnectJob: Job? = null

    init {
        // Zero-Configuration Global Cloud Sync started automatically
    }

    /**
     * Settings configuration (no-op for zero-config global mode to prevent manual setup errors)
     */
    fun configureSyncSettings(mode: String, workspaceKey: String, localIp: String, localPort: Int) {
        val key = workspaceKey.trim().lowercase(Locale.ROOT).ifEmpty { "global_practice" }
        _cloudWorkspaceKey.value = key
        
        Log.d(TAG, "Sync configuration updated, reconnecting on Global Cloud with Workspace: $key")
        val email = currentActiveUserEmail
        if (email != null) {
            connectClientForUser(email, forceReconnect = true)
        }
    }

    fun startSyncServer() {
        // Legacy support
    }

    fun stopSyncServer() {
        // Legacy support
    }

    /**
     * Connect client WebSocket on login state change
     */
    fun connectClientForUser(email: String, forceReconnect: Boolean = false) {
        if (currentActiveUserEmail == email && (_clientConnected.value || isClientConnectingFlag) && !forceReconnect) return
        
        disconnectSyncClient()
        currentActiveUserEmail = email
        reconnectJob?.cancel()

        clientScope.launch {
            try {
                isClientConnectingFlag = true
                _connectionError.value = "Initializing Firebase Sync..."

                // Initialize Firebase if not already initialized
                val apps = FirebaseApp.getApps(NutriMonitorApp.instance)
                if (apps.isNotEmpty()) {
                    isFirebaseInitialized = true
                }

                if (!isFirebaseInitialized) {
                    val dbUrl = com.example.BuildConfig.FIREBASE_DB_URL
                    val appId = com.example.BuildConfig.FIREBASE_APP_ID
                    val apiKey = com.example.BuildConfig.FIREBASE_API_KEY
                    
                    if (dbUrl.isNullOrEmpty()) {
                        _connectionError.value = "Missing FIREBASE_DB_URL in Secrets"
                        _clientConnected.value = false
                        isClientConnectingFlag = false
                        return@launch
                    }

                    try {
                        val options = FirebaseOptions.Builder()
                            .setProjectId("nutrimonitor2")
                            .setStorageBucket("nutrimonitor2.firebasestorage.app")
                            .setApplicationId(appId)
                            .setApiKey(apiKey)
                            .setDatabaseUrl(dbUrl)
                            .build()
                        FirebaseApp.initializeApp(NutriMonitorApp.instance, options)
                        isFirebaseInitialized = true
                        Log.d(TAG, "Firebase initialized manually via Secrets")
                    } catch (e: Exception) {
                        Log.e(TAG, "Firebase init error: ${e.message}")
                    }
                }

                if (isFirebaseInitialized) {
                    val firebaseUser = try { FirebaseAuth.getInstance().currentUser } catch (_: Throwable) { null }
                    if (firebaseUser == null) {
                        Log.d(TAG, "Deferring RTDB sync_events listener until Firebase Auth sign-in completes.")
                        _connectionError.value = "Waiting for sign-in..."
                        _clientConnected.value = false
                        isClientConnectingFlag = false
                        scheduleReconnection(email)
                        return@launch
                    }

                    val dbUrl = com.example.BuildConfig.FIREBASE_DB_URL
                    syncRef = if (dbUrl.isNotEmpty()) {
                        FirebaseDatabase.getInstance(dbUrl).getReference("sync_events")
                    } else {
                        FirebaseDatabase.getInstance().getReference("sync_events")
                    }
                    
                    messagesListener = object : ChildEventListener {
                        override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                            try {
                                val text = extractPayloadString(snapshot)
                                if (text != null) {
                                    processReceivedSyncPayload(text)
                                }
                            } catch (e: Throwable) {
                                Log.e(TAG, "Error in messagesListener onChildAdded: ${e.message}", e)
                            }
                            // Clean up event after 45 seconds so concurrent devices have time to receive it
                            clientScope.launch {
                                delay(45000L)
                                try {
                                    snapshot.ref.removeValue()
                                } catch (ignored: Throwable) {}
                            }
                        }
                        override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
                        override fun onChildRemoved(snapshot: DataSnapshot) {}
                        override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
                        override fun onCancelled(error: DatabaseError) {
                            Log.e(TAG, "Firebase sync error: ${error.message}")
                            _connectionError.value = error.message
                            _clientConnected.value = false
                        }
                    }
                    
                    syncRef?.addChildEventListener(messagesListener!!)

                    // Listen to actual connection status
                    connectedRef = FirebaseDatabase.getInstance(dbUrl.ifEmpty { "https://nutrimonitor2-default-rtdb.asia-southeast1.firebasedatabase.app" }).getReference(".info/connected")
                    connectedListener = object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            val connected = snapshot.getValue(Boolean::class.java) ?: false
                            if (connected) {
                                isClientConnectingFlag = false
                                _clientConnected.value = true
                                _connectionError.value = null
                                Log.d(TAG, "Firebase Auto-Sync connected to Network successfully!")
                                
                                // Request sync on successful network connection
                                clientScope.launch {
                                    delay(500)
                                    val req = JSONObject().apply {
                                        put("appId", "nutrimonitor_v4")
                                        put("type", "SYNC_REQUEST")
                                    }
                                    broadcastFirebaseEvent(req.toString())
                                    syncPendingOfflineFoodLogs()
                                }
                            } else {
                                _clientConnected.value = false
                                if (!isClientConnectingFlag) {
                                    _connectionError.value = "Disconnected from Firebase Network..."
                                }
                            }
                        }

                        override fun onCancelled(error: DatabaseError) {
                            _connectionError.value = "Connection check failed: ${error.message}"
                        }
                    }
                    connectedRef?.addValueEventListener(connectedListener!!)

                    isClientConnectingFlag = true
                    _connectionError.value = "Establishing Firebase Network Connection..."
                    
                    // Proactively broadcast only the local logged-in user to sync across devices on connection, avoiding O(N) database blasts
                    if (email.isNotEmpty()) {
                        val myUser = NutriMonitorApp.database.userDao().getUserDirect(email)
                        if (myUser != null) {
                            transmitUserSync(myUser)
                        }
                    }

                    // Wait for the sync listener to handle the request sync
                } else {
                    _connectionError.value = "Firebase failed to initialize"
                    _clientConnected.value = false
                    isClientConnectingFlag = false
                }
            } catch (e: Exception) {
                isClientConnectingFlag = false
                _clientConnected.value = false
                _connectionError.value = e.message
                scheduleReconnection(email)
                Log.e(TAG, "Client initialization error: $e")
            }
        }
    }

    private fun broadcastFirebaseEvent(jsonString: String) {
        if (_clientConnected.value && syncRef != null) {
            syncRef?.push()?.setValue(jsonString)
        }
    }

    private fun scheduleReconnection(email: String) {
        reconnectJob?.cancel()
        reconnectJob = clientScope.launch {
            delay(5000)
            if (currentActiveUserEmail == email && !_clientConnected.value) {
                Log.d(TAG, "Attempting background reconnection for $email...")
                connectClientForUser(email)
            }
        }
    }

    /**
     * Disconnect sync client
     */
    fun disconnectSyncClient() {
        try {
            reconnectJob?.cancel()
            reconnectJob = null
            messagesListener?.let { syncRef?.removeEventListener(it) }
            connectedListener?.let { connectedRef?.removeEventListener(it) }
            syncRef = null
            connectedRef = null
            connectedListener = null
            messagesListener = null
            currentActiveUserEmail = null
            isClientConnectingFlag = false
            _clientConnected.value = false
            _connectionError.value = null
        } catch (e: Exception) {
            Log.e(TAG, "Exception during disconnection: ${e.message}")
        }
    }

    fun encodeEmailForFirebase(email: String): String {
        return email.lowercase(Locale.ROOT).trim()
            .replace(".", "_dot_")
            .replace("@", "_at_")
            .replace("#", "_hash_")
            .replace("$", "_dollar_")
            .replace("[", "_lb_")
            .replace("]", "_rb_")
    }

    /**
     * Broadcast dynamic chat updates to active server socket
     */
    fun transmitChatMessage(chatMessage: ChatMessage) {
        clientScope.launch {
            try {
                val packet = JSONObject().apply {
                    put("appId", "nutrimonitor_v4")
                    put("senderClientId", clientInstanceId)
                    put("type", "CHAT")
                    put("sender", chatMessage.senderEmail)
                    put("receiver", chatMessage.receiverEmail)
                    put("message", chatMessage.message)
                    put("timestamp", chatMessage.timestamp)
                    chatMessage.attachmentPath?.let { put("attachmentPath", it) }
                }
                val payload = packet.toString()
                broadcastFirebaseEvent(payload)
                Log.d(TAG, "Transmitted CHAT payload: $payload")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to transmit CHAT: ${e.message}")
            }
        }
    }

    fun transmitReminder(reminder: com.example.data.model.Reminder) {
        clientScope.launch {
            try {
                val packet = JSONObject().apply {
                    put("appId", "nutrimonitor_v4")
                    put("senderClientId", clientInstanceId)
                    put("type", "REMINDER_SYNC")
                    put("id", reminder.id)
                    put("doctorEmail", reminder.doctorEmail)
                    put("patientEmail", reminder.patientEmail)
                    put("message", reminder.message)
                    put("timestamp", reminder.timestamp)
                }
                val payload = packet.toString()
                broadcastFirebaseEvent(payload)
                Log.d(TAG, "Transmitted REMINDER_SYNC payload: $payload")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to transmit REMINDER_SYNC: ${e.message}")
            }
        }
    }

    fun transmitTypingStatus(senderEmail: String, receiverEmail: String, isTyping: Boolean) {
        clientScope.launch {
            try {
                val packet = JSONObject().apply {
                    put("appId", "nutrimonitor_v4")
                    put("senderClientId", clientInstanceId)
                    put("type", "TYPING_STATUS")
                    put("sender", senderEmail)
                    put("receiver", receiverEmail)
                    put("isTyping", isTyping)
                }
                broadcastFirebaseEvent(packet.toString())
            } catch (e: Exception) {
                Log.e(TAG, "Failed to transmit TYPING_STATUS: ${e.message}")
            }
        }
    }

    /**
     * Broadcast dynamic call updates
     */
    fun transmitCallSession(session: CallSession, action: String) {
        clientScope.launch {
            try {
                val packet = JSONObject().apply {
                    put("appId", "nutrimonitor_v4")
                    put("senderClientId", clientInstanceId)
                    put("type", "CALL")
                    put("action", action)
                    put("doctorEmail", session.doctorEmail)
                    put("patientEmail", session.patientEmail)
                    put("requestedBy", session.requestedBy)
                    put("status", session.status)
                    put("sessionId", session.id)
                    put("roomName", session.roomName)
                }
                val payload = packet.toString()
                broadcastFirebaseEvent(payload)
                Log.d(TAG, "Transmitted CALL payload ($action): $payload")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to transmit CALL: ${e.message}")
            }
        }
    }

    fun transmitWebRtcSignal(targetEmail: String, signalType: String, remoteSdp: String) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "WEBRTC_SIGNAL")
                        put("targetEmail", targetEmail)
                        put("signalType", signalType)
                        put("sdpOrIce", remoteSdp)
                    }
                    broadcastFirebaseEvent(packet.toString())
                } catch (e: Exception) {}
            }
        }
    }

    fun transmitUserSync(user: User) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "USER_SYNC")
                        put("email", user.email)
                        put("name", user.name)
                        put("role", user.role)
                        put("passwordHash", user.passwordHash)
                        put("clinicSpecialty", user.clinicSpecialty)
                        put("hospitalName", user.hospitalName)
                        put("approved", user.approved)
                        put("isSuspended", user.isSuspended)
                        put("connectedDoctorEmail", user.connectedDoctorEmail ?: "")
                        put("isOnline", user.isOnline)
                        put("dailySteps", user.dailySteps)
                        put("walkingTimeSeconds", user.walkingTimeSeconds)
                        put("sittingTimeSeconds", user.sittingTimeSeconds)
                        put("standingTimeSeconds", user.standingTimeSeconds)
                        put("joggingTimeSeconds", user.joggingTimeSeconds)
                        put("distanceKm", user.distanceKm)
                        put("activityCalories", user.activityCalories)
                        put("mealsLoggedCount", user.mealsLoggedCount)
                        put("caloriesConsumed", user.caloriesConsumed)
                        put("waterIntakeMl", user.waterIntakeMl)
                        put("appointmentsCount", user.appointmentsCount)
                        put("prescriptionsCount", user.prescriptionsCount)
                        put("heightCm", user.heightCm.toDouble())
                        put("weightKg", user.weightKg.toDouble())
                        put("lastUpdatedTime", user.lastUpdatedTime)
                        put("trackingEnabled", user.trackingEnabled)
                        put("age", user.age)
                        put("gender", user.gender)
                        put("city", user.city)
                        
                        // Sync specialized/hospital fields
                        user.patientId?.let { put("patientId", it) }
                        user.bloodGroup?.let { put("bloodGroup", it) }
                        user.assignedHospitalEmail?.let { put("assignedHospitalEmail", it) }
                        put("registrationDate", user.registrationDate)
                        user.hospitalType?.let { put("hospitalType", it) }
                        user.registrationNumber?.let { put("registrationNumber", it) }
                        user.licenseNumber?.let { put("licenseNumber", it) }
                        user.address?.let { put("address", it) }
                        user.state?.let { put("state", it) }
                        user.country?.let { put("country", it) }
                        user.pinCode?.let { put("pinCode", it) }
                        user.phoneNumber?.let { put("phoneNumber", it) }
                        user.website?.let { put("website", it) }
                        user.adminName?.let { put("adminName", it) }
                        user.adminPhone?.let { put("adminPhone", it) }
                        put("languagePref", user.languagePref)
                        put("gpaqMetMinutesPerWeek", user.gpaqMetMinutesPerWeek)
                        put("gpaqMeetsWho", user.gpaqMeetsWho)
                        put("gpaqCategory", user.gpaqCategory)
                        put("gpaqAvgDailyActiveMins", user.gpaqAvgDailyActiveMins)
                        put("gpaqSittingMinutesPerDay", user.gpaqSittingMinutesPerDay)
                        put("gpaqWorkPercent", user.gpaqWorkPercent)
                        put("gpaqTravelPercent", user.gpaqTravelPercent)
                        put("gpaqRecreationPercent", user.gpaqRecreationPercent)
                        put("gpaqDidVigorous", user.gpaqDidVigorous)
                        put("lastGpaqTimestamp", user.lastGpaqTimestamp)
                        put("latestWaistCm", user.latestWaistCm)
                        put("lastWaistTimestamp", user.lastWaistTimestamp)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted USER_SYNC payload: $packet")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit USER_SYNC: ${e.message}")
                }
            }
        }
    }

    fun transmitUserDelete(email: String) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "USER_DELETE")
                        put("email", email)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted USER_DELETE payload: $packet")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit USER_DELETE: ${e.message}")
                }
            }
        }
    }

    fun transmitFoodSync(log: FoodLog) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "FOOD_SYNC")
                        put("id", log.id)
                        put("patientEmail", log.patientEmail)
                        put("foodName", log.foodName)
                        put("quantity", log.quantity)
                        put("unit", log.unit)
                        put("calories", log.calories)
                        put("carbs", log.carbs)
                        put("protein", log.protein)
                        put("fat", log.fat)
                        put("fiber", log.fiber)
                        put("timestamp", log.timestamp)
                        put("mealType", log.mealType)
                        put("isLate", log.isLate)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    NutriMonitorApp.database.foodLogDao().markLogAsSynced(log.id)
                    Log.d(TAG, "Transmitted FOOD_SYNC payload and marked synced for ID: ${log.id}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit FOOD_SYNC: ${e.message}")
                }
            }
        } else {
            Log.d(TAG, "Device is offline. Food log ID ${log.id} safely cached in local Room database.")
        }
    }

    fun syncPendingOfflineFoodLogs() {
        clientScope.launch(Dispatchers.IO) {
            try {
                val unsynced = NutriMonitorApp.database.foodLogDao().getUnsyncedLogs()
                if (unsynced.isNotEmpty()) {
                    Log.d(TAG, "Syncing ${unsynced.size} cached offline food logs to Firebase...")
                    for (log in unsynced) {
                        val packet = JSONObject().apply {
                            put("appId", "nutrimonitor_v4")
                            put("senderClientId", clientInstanceId)
                            put("type", "FOOD_SYNC")
                            put("id", log.id)
                            put("patientEmail", log.patientEmail)
                            put("foodName", log.foodName)
                            put("quantity", log.quantity)
                            put("unit", log.unit)
                            put("calories", log.calories)
                            put("carbs", log.carbs)
                            put("protein", log.protein)
                            put("fat", log.fat)
                            put("fiber", log.fiber)
                            put("timestamp", log.timestamp)
                            put("mealType", log.mealType)
                            put("isLate", log.isLate)
                        }
                        broadcastFirebaseEvent(packet.toString())
                        NutriMonitorApp.database.foodLogDao().markLogAsSynced(log.id)
                        Log.d(TAG, "Successfully synced cached offline food log ${log.id} (${log.foodName})")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error during offline food logs sync: ${e.message}")
            }
        }
    }

    fun transmitFoodDelete(id: Long) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "FOOD_DELETE")
                        put("id", id)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted FOOD_DELETE payload: $packet")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit FOOD_DELETE: ${e.message}")
                }
            }
        }
    }

    fun transmitAdminRequestSync(request: com.example.data.model.AdminRequest) {
        clientScope.launch {
            try {
                val packet = JSONObject().apply {
                    put("appId", "nutrimonitor_v4")
                    put("senderClientId", clientInstanceId)
                    put("type", "ADMIN_REQ_SYNC")
                    put("id", request.id)
                    put("doctorEmail", request.doctorEmail)
                    put("doctorName", request.doctorName)
                    put("requestType", request.requestType)
                    put("description", request.description)
                    put("status", request.status)
                    put("timestamp", request.timestamp)
                }
                val payload = packet.toString()
                broadcastFirebaseEvent(payload)
                Log.d(TAG, "Transmitted ADMIN_REQ_SYNC payload: $payload")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to transmit ADMIN_REQ_SYNC: ${e.message}")
            }
        }
    }

    fun transmitAdminRequestDelete(id: Long) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "ADMIN_REQ_DELETE")
                        put("id", id)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted ADMIN_REQ_DELETE payload: $packet")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit ADMIN_REQ_DELETE: ${e.message}")
                }
            }
        }
    }

    fun transmitActivitySync(session: com.example.data.model.ActivitySession) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("type", "ACTIVITY_SYNC")
                        // Ensure required fields
                        put("id", session.id)
                        put("patientEmail", session.patientEmail)
                        put("steps", session.steps)
                        put("walkingTimeSeconds", session.walkingTimeSeconds)
                        put("sittingTimeSeconds", session.sittingTimeSeconds)
                        put("standingTimeSeconds", session.standingTimeSeconds)
                        put("joggingTimeSeconds", session.joggingTimeSeconds)
                        put("distanceKm", session.distanceKm)
                        put("caloriesBurned", session.caloriesBurned)
                        put("timestamp", session.timestamp)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted ACTIVITY_SYNC payload: $packet")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit ACTIVITY_SYNC: ${e.message}")
                }
            }
        }
    }

    fun transmitGpaqSync(assessment: com.example.data.model.GpaqAssessment) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "GPAQ_SYNC")
                        put("id", assessment.id)
                        put("patientEmail", assessment.patientEmail)
                        put("p1VigorousWork", assessment.p1VigorousWork)
                        put("p2VigorousWorkDays", assessment.p2VigorousWorkDays)
                        put("p3aVigorousWorkHours", assessment.p3aVigorousWorkHours)
                        put("p3bVigorousWorkMinutes", assessment.p3bVigorousWorkMinutes)
                        put("p4ModerateWork", assessment.p4ModerateWork)
                        put("p5ModerateWorkDays", assessment.p5ModerateWorkDays)
                        put("p6aModerateWorkHours", assessment.p6aModerateWorkHours)
                        put("p6bModerateWorkMinutes", assessment.p6bModerateWorkMinutes)
                        put("p7TravelActive", assessment.p7TravelActive)
                        put("p8TravelDays", assessment.p8TravelDays)
                        put("p9aTravelHours", assessment.p9aTravelHours)
                        put("p9bTravelMinutes", assessment.p9bTravelMinutes)
                        put("p10VigorousRecreation", assessment.p10VigorousRecreation)
                        put("p11VigorousRecreationDays", assessment.p11VigorousRecreationDays)
                        put("p12aVigorousRecreationHours", assessment.p12aVigorousRecreationHours)
                        put("p12bVigorousRecreationMinutes", assessment.p12bVigorousRecreationMinutes)
                        put("p13ModerateRecreation", assessment.p13ModerateRecreation)
                        put("p14ModerateRecreationDays", assessment.p14ModerateRecreationDays)
                        put("p15aModerateRecreationHours", assessment.p15aModerateRecreationHours)
                        put("p15bModerateRecreationMinutes", assessment.p15bModerateRecreationMinutes)
                        put("p16aSittingHours", assessment.p16aSittingHours)
                        put("p16bSittingMinutes", assessment.p16bSittingMinutes)
                        put("totalWeeklyMetMinutes", assessment.totalWeeklyMetMinutes)
                        put("meetsWhoRecommendations", assessment.meetsWhoRecommendations)
                        put("whoClassification", assessment.whoClassification)
                        put("totalWeeklyActiveMinutes", assessment.totalWeeklyActiveMinutes)
                        put("avgDailyActiveMinutes", assessment.avgDailyActiveMinutes)
                        put("workAvgDailyMinutes", assessment.workAvgDailyMinutes)
                        put("travelAvgDailyMinutes", assessment.travelAvgDailyMinutes)
                        put("recreationAvgDailyMinutes", assessment.recreationAvgDailyMinutes)
                        put("percentWork", assessment.percentWork)
                        put("percentTravel", assessment.percentTravel)
                        put("percentRecreation", assessment.percentRecreation)
                        put("didWorkActivity", assessment.didWorkActivity)
                        put("didTravelActivity", assessment.didTravelActivity)
                        put("didRecreationActivity", assessment.didRecreationActivity)
                        put("didVigorousActivity", assessment.didVigorousActivity)
                        put("sittingMinutesPerDay", assessment.sittingMinutesPerDay)
                        put("timestamp", assessment.timestamp)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted GPAQ_SYNC payload for ${assessment.patientEmail}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit GPAQ_SYNC: ${e.message}")
                }
            }
        }
    }

    fun transmitWaistSync(log: com.example.data.model.WaistCircumferenceLog) {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "WAIST_SYNC")
                        put("id", log.id)
                        put("patientEmail", log.patientEmail)
                        put("doctorEmail", log.doctorEmail)
                        put("waistCm", log.waistCm)
                        put("date", log.date)
                        put("weekKey", log.weekKey)
                        put("notes", log.notes)
                        put("timestamp", log.timestamp)
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted WAIST_SYNC payload for ${log.patientEmail} (${log.weekKey})")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit WAIST_SYNC: ${e.message}")
                }
            }
        }
    }

    fun transmitWipeDatabase() {
        if (_clientConnected.value) {
            clientScope.launch {
                try {
                    val packet = JSONObject().apply {
                        put("appId", "nutrimonitor_v4")
                        put("senderClientId", clientInstanceId)
                        put("type", "WIPE_ALL_ACCOUNTS")
                    }
                    broadcastFirebaseEvent(packet.toString())
                    Log.d(TAG, "Transmitted WIPE_ALL_ACCOUNTS payload: $packet")
                    
                    // Trigger Firebase global cleanup operation to delete all user references
                    syncRef?.removeValue()?.addOnCompleteListener {
                        Log.d(TAG, "Firebase remote cleanup operation completed: All global references deleted.")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to transmit WIPE_ALL_ACCOUNTS: ${e.message}")
                }
            }
        }
    }

    /**
     * Safely extracts string payload from a Firebase DataSnapshot, handling both
     * direct JSON String values and HashMap / Map objects without throwing DatabaseException.
     * Non-JSON primitives (integers, timestamps, etc.) return null.
     */
    private fun extractPayloadString(snapshot: DataSnapshot): String? {
        val raw = try { snapshot.value } catch (e: Throwable) { null } ?: return null
        return when (raw) {
            is String -> {
                val trimmed = raw.trim()
                if (trimmed.startsWith("{") && trimmed.endsWith("}")) trimmed else null
            }
            is Map<*, *> -> {
                try {
                    val json = JSONObject()
                    raw.forEach { (k, v) ->
                        if (k != null) json.put(k.toString(), v)
                    }
                    json.toString()
                } catch (e: Throwable) {
                    null
                }
            }
            else -> null
        }
    }

    /**
     * Process arriving raw synchronization payloads
     */
    private fun processReceivedSyncPayload(rawText: String) {
        val trimmed = rawText.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return
        }
        try {
            val json = JSONObject(trimmed)
            
            // Ignore messages from other apps using the demo PieSocket channel 1
            if (json.optString("appId") != "nutrimonitor_v4") return

            // Drop self-sent messages via senderClientId filtering
            val senderId = json.optString("senderClientId")
            if (senderId.isNotEmpty() && senderId == clientInstanceId) {
                return
            }
            
            val appRepo = NutriMonitorApp.repository
            val myEmail = currentActiveUserEmail?.lowercase(Locale.ROOT)?.trim()
                ?: NutriMonitorApp.instance.getSharedPreferences("nutrimonitor_prefs", Context.MODE_PRIVATE)
                    .getString("logged_in_user_email", null)?.lowercase(Locale.ROOT)?.trim()
                ?: NutriMonitorApp.instance.getSharedPreferences("nutrimonitor_prefs", Context.MODE_PRIVATE)
                    .getString("current_user_email", null)?.lowercase(Locale.ROOT)?.trim()
                ?: ""

            when (json.optString("type")) {
                "WEBRTC_SIGNAL" -> {
                    _webRtcSignals.tryEmit(json)
                }
                "CHAT" -> {
                    val sender = json.optString("sender", "").lowercase(Locale.ROOT).trim()
                    val receiver = json.optString("receiver", "").lowercase(Locale.ROOT).trim()
                    val msgText = json.optString("message", "")
                    val timestamp = json.optLong("timestamp", System.currentTimeMillis())
                    val attachmentPath = if (json.has("attachmentPath") && !json.isNull("attachmentPath")) json.optString("attachmentPath") else null

                    // Support multi-device synchronizing of sent/received messages
                    if (sender.isNotBlank() && receiver.isNotBlank() && msgText.isNotBlank() && (receiver == myEmail || sender == myEmail)) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                val messageToInsert = ChatMessage(
                                    senderEmail = sender,
                                    receiverEmail = receiver,
                                    message = msgText,
                                    timestamp = timestamp,
                                    attachmentPath = attachmentPath
                                )
                                appRepo.sendMessage(messageToInsert)
                                Log.d(TAG, "Successfully committed received WS chat message into Room: $msgText")

                                // Only pop notification if we are the recipient of the message
                                if (receiver == myEmail) {
                                    val senderName = sender.substringBefore("@").replaceFirstChar { it.titlecase() }
                                    NotificationHelper.showNotification(
                                        context = NutriMonitorApp.instance,
                                        title = "Message from $senderName",
                                        body = msgText
                                    )
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Uncaught error during received WS message processing: ${e.message}", e)
                            }
                        }
                    }
                }
                "REMINDER_SYNC" -> {
                    val id = json.optLong("id", System.currentTimeMillis())
                    val doctorEmail = json.optString("doctorEmail", "")
                    val patientEmail = json.optString("patientEmail", "").lowercase(Locale.ROOT).trim()
                    val message = json.optString("message", "")
                    val timestamp = json.optLong("timestamp", System.currentTimeMillis())

                    if (patientEmail.isNotBlank() && message.isNotBlank()) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                val r = com.example.data.model.Reminder(
                                    id = id,
                                    doctorEmail = doctorEmail,
                                    patientEmail = patientEmail,
                                    message = message,
                                    timestamp = timestamp
                                )
                                NutriMonitorApp.database.reminderDao().insertReminder(r)
                                Log.d(TAG, "Processed REMINDER_SYNC for patient $patientEmail")

                                if (patientEmail == myEmail) {
                                    NotificationHelper.showNotification(
                                        context = NutriMonitorApp.instance,
                                        title = "New Doctor Reminder",
                                        body = message
                                    )
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in REMINDER_SYNC processing: ${e.message}")
                            }
                        }
                    }
                }
                "TYPING_STATUS" -> {
                    val sender = json.optString("sender", "").lowercase(Locale.ROOT).trim()
                    val receiver = json.optString("receiver", "").lowercase(Locale.ROOT).trim()
                    val isTyping = json.optBoolean("isTyping", false)

                    if (receiver == myEmail && sender.isNotBlank()) {
                        val currentMap = _typingUsers.value.toMutableMap()
                        if (isTyping) {
                            currentMap[sender] = true
                        } else {
                            currentMap.remove(sender)
                        }
                        _typingUsers.value = currentMap
                    }
                }
                "CALL" -> {
                    val action = json.optString("action", "")
                    val docEmail = json.optString("doctorEmail", "").lowercase(Locale.ROOT).trim()
                    val patEmail = json.optString("patientEmail", "").lowercase(Locale.ROOT).trim()
                    val requestedBy = json.optString("requestedBy", "")
                    val status = json.optString("status", "")
                    val sId = json.optLong("sessionId", 0L)
                    val roomName = json.optString("roomName", "")

                    // Ensure this call involves us
                    if (docEmail.isNotBlank() && patEmail.isNotBlank() && (myEmail == docEmail || myEmail == patEmail)) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                if (action == "REQUEST") {
                                    val expectedRecipient = if (requestedBy == "DOCTOR") patEmail else docEmail
                                    if (myEmail == expectedRecipient) {
                                        // Check if user is currently engaged in an ACTIVE call
                                        val activeCall = appRepo.getActiveCallForUserDirect(myEmail)
                                        if (activeCall != null && activeCall.id != sId) {
                                            Log.d(TAG, "Recipient $myEmail is currently busy in active call (${activeCall.id}). Sending BUSY response to caller.")
                                            val busySession = CallSession(
                                                id = sId,
                                                doctorEmail = docEmail,
                                                patientEmail = patEmail,
                                                status = "BUSY",
                                                requestedBy = requestedBy,
                                                roomName = roomName
                                            )
                                            transmitCallSession(busySession, "BUSY")
                                            appRepo.requestCall(docEmail, patEmail, requestedBy, roomName, sId, status = "BUSY")
                                            return@launch
                                        }

                                        // Insert a new call slot in the local Room
                                        val actualId = appRepo.requestCall(docEmail, patEmail, requestedBy, roomName, sId)
                                        Log.d(TAG, "Received incoming WS Video Call slot! Committed to Room database: $actualId")
                                        
                                        val callerName = if (requestedBy == "DOCTOR") "Dr. " + docEmail.substringBefore("@") else patEmail.substringBefore("@")
                                        NotificationHelper.showNotification(
                                            context = NutriMonitorApp.instance,
                                            title = "Incoming Consultation Request",
                                            body = "$callerName is calling you right now! Open NutriMonitor to join."
                                        )
                                    }
                                } else if (action == "BUSY") {
                                    if (sId != 0L) {
                                        appRepo.updateCallStatus(sId, "BUSY")
                                        Log.d(TAG, "Remote partner is BUSY in another call. Local Room call ID $sId updated to BUSY")
                                    }
                                } else if (action == "ACCEPT" || action == "DECLINE" || action == "COMPLETED") {
                                    if (sId != 0L) {
                                        appRepo.updateCallStatus(sId, status)
                                        Log.d(TAG, "WS partner completed actions. Local Room call ID $sId status modified to $status")
                                    }
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Uncaught error during received WS call session processing: ${e.message}", e)
                            }
                        }
                    }
                }
                "SYNC_REQUEST" -> {
                    // Respond to sync requests from other devices
                    clientScope.launch(Dispatchers.IO) {
                        try {
                            Log.d(TAG, "Received SYNC_REQUEST from remote peer. Transmitting local state...")
                            
                            // Transmit ONLY the currently logged-in user to synchronize accounts across devices without rate limit exhaustion
                            if (myEmail.isNotEmpty()) {
                                val myUser = NutriMonitorApp.database.userDao().getUserDirect(myEmail)
                                if (myUser != null) {
                                    transmitUserSync(myUser)
                                    delay(50)
                                }
                            }

                            if (myEmail.isNotEmpty()) {
                                val myLogs = NutriMonitorApp.database.foodLogDao().getLogsForPatientDirect(myEmail)
                                for (l in myLogs) {
                                    transmitFoodSync(l)
                                    delay(50)
                                }
                                
                                val myActivitySessions = NutriMonitorApp.database.activitySessionDao().getActivitySessionsForPatientDirect(myEmail)
                                for (s in myActivitySessions) {
                                    transmitActivitySync(s)
                                    delay(50)
                                }

                                val myGpaqAssessments = NutriMonitorApp.database.gpaqAssessmentDao().getAssessmentsForPatientDirect(myEmail)
                                for (g in myGpaqAssessments) {
                                    transmitGpaqSync(g)
                                    delay(50)
                                }
                            }
                            
                            // Also transmit all Admin Requests if admin
                            val myUser = NutriMonitorApp.database.userDao().getUserDirect(myEmail)
                            if (myUser?.role == "ADMIN") {
                                val allAdminRequests = NutriMonitorApp.database.adminRequestDao().getAllAdminRequestsDirect()
                                for (r in allAdminRequests) {
                                    transmitAdminRequestSync(r)
                                    delay(50)
                                }
                            }
                            
                            Log.d(TAG, "Sent sync response for local users to remote peer.")
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed responding to SYNC_REQUEST: ${e.message}")
                        }
                    }
                }
                "ACTIVITY_SYNC" -> {
                    val id = json.optLong("id", System.currentTimeMillis())
                    val patientEmail = json.optString("patientEmail", "").lowercase(Locale.ROOT).trim()
                    val steps = json.optInt("steps", 0)
                    val walkingTimeSeconds = json.optInt("walkingTimeSeconds", 0)
                    val sittingTimeSeconds = json.optInt("sittingTimeSeconds", 0)
                    val standingTimeSeconds = json.optInt("standingTimeSeconds", 0)
                    val joggingTimeSeconds = json.optInt("joggingTimeSeconds", 0)
                    val distanceKm = json.optDouble("distanceKm", 0.0)
                    val caloriesBurned = json.optInt("caloriesBurned", 0)
                    val timestamp = json.optLong("timestamp", System.currentTimeMillis())

                    if (patientEmail.isNotBlank()) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                val session = com.example.data.model.ActivitySession(
                                    id = id,
                                    patientEmail = patientEmail,
                                    steps = steps,
                                    walkingTimeSeconds = walkingTimeSeconds,
                                    sittingTimeSeconds = sittingTimeSeconds,
                                    standingTimeSeconds = standingTimeSeconds,
                                    joggingTimeSeconds = joggingTimeSeconds,
                                    distanceKm = distanceKm,
                                    caloriesBurned = caloriesBurned,
                                    timestamp = timestamp
                                )
                                NutriMonitorApp.database.activitySessionDao().insertActivitySession(session)
                                Log.d(TAG, "Processed ACTIVITY_SYNC for session ID $id")
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in ACTIVITY_SYNC processing: ${e.message}")
                            }
                        }
                    }
                }
                "GPAQ_SYNC" -> {
                    val id = json.optLong("id", 0L)
                    val patientEmail = json.optString("patientEmail", "").lowercase(Locale.ROOT).trim()
                    if (patientEmail.isNotBlank()) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                val assessment = com.example.data.model.GpaqAssessment(
                                    id = id,
                                    patientEmail = patientEmail,
                                    p1VigorousWork = json.optBoolean("p1VigorousWork", false),
                                    p2VigorousWorkDays = json.optInt("p2VigorousWorkDays", 0),
                                    p3aVigorousWorkHours = json.optInt("p3aVigorousWorkHours", 0),
                                    p3bVigorousWorkMinutes = json.optInt("p3bVigorousWorkMinutes", 0),
                                    p4ModerateWork = json.optBoolean("p4ModerateWork", false),
                                    p5ModerateWorkDays = json.optInt("p5ModerateWorkDays", 0),
                                    p6aModerateWorkHours = json.optInt("p6aModerateWorkHours", 0),
                                    p6bModerateWorkMinutes = json.optInt("p6bModerateWorkMinutes", 0),
                                    p7TravelActive = json.optBoolean("p7TravelActive", false),
                                    p8TravelDays = json.optInt("p8TravelDays", 0),
                                    p9aTravelHours = json.optInt("p9aTravelHours", 0),
                                    p9bTravelMinutes = json.optInt("p9bTravelMinutes", 0),
                                    p10VigorousRecreation = json.optBoolean("p10VigorousRecreation", false),
                                    p11VigorousRecreationDays = json.optInt("p11VigorousRecreationDays", 0),
                                    p12aVigorousRecreationHours = json.optInt("p12aVigorousRecreationHours", 0),
                                    p12bVigorousRecreationMinutes = json.optInt("p12bVigorousRecreationMinutes", 0),
                                    p13ModerateRecreation = json.optBoolean("p13ModerateRecreation", false),
                                    p14ModerateRecreationDays = json.optInt("p14ModerateRecreationDays", 0),
                                    p15aModerateRecreationHours = json.optInt("p15aModerateRecreationHours", 0),
                                    p15bModerateRecreationMinutes = json.optInt("p15bModerateRecreationMinutes", 0),
                                    p16aSittingHours = json.optInt("p16aSittingHours", 0),
                                    p16bSittingMinutes = json.optInt("p16bSittingMinutes", 0),
                                    totalWeeklyMetMinutes = json.optDouble("totalWeeklyMetMinutes", 0.0),
                                    meetsWhoRecommendations = json.optBoolean("meetsWhoRecommendations", false),
                                    whoClassification = json.optString("whoClassification", "Does not meet WHO recommendations"),
                                    totalWeeklyActiveMinutes = json.optInt("totalWeeklyActiveMinutes", 0),
                                    avgDailyActiveMinutes = json.optDouble("avgDailyActiveMinutes", 0.0),
                                    workAvgDailyMinutes = json.optDouble("workAvgDailyMinutes", 0.0),
                                    travelAvgDailyMinutes = json.optDouble("travelAvgDailyMinutes", 0.0),
                                    recreationAvgDailyMinutes = json.optDouble("recreationAvgDailyMinutes", 0.0),
                                    percentWork = json.optDouble("percentWork", 0.0),
                                    percentTravel = json.optDouble("percentTravel", 0.0),
                                    percentRecreation = json.optDouble("percentRecreation", 0.0),
                                    didWorkActivity = json.optBoolean("didWorkActivity", false),
                                    didTravelActivity = json.optBoolean("didTravelActivity", false),
                                    didRecreationActivity = json.optBoolean("didRecreationActivity", false),
                                    didVigorousActivity = json.optBoolean("didVigorousActivity", false),
                                    sittingMinutesPerDay = json.optInt("sittingMinutesPerDay", 0),
                                    timestamp = json.optLong("timestamp", System.currentTimeMillis())
                                )
                                NutriMonitorApp.database.gpaqAssessmentDao().insertAssessment(assessment)
                                Log.d(TAG, "Processed GPAQ_SYNC for $patientEmail")
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in GPAQ_SYNC processing: ${e.message}")
                            }
                        }
                    }
                }
                "WAIST_SYNC" -> {
                    val patientEmail = json.optString("patientEmail", "").lowercase(Locale.ROOT).trim()
                    val weekKey = json.optString("weekKey", "").trim()
                    if (patientEmail.isNotBlank() && weekKey.isNotBlank()) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                val dao = NutriMonitorApp.database.waistCircumferenceDao()
                                val existing = dao.getLogForWeek(patientEmail, weekKey)
                                val timestamp = json.optLong("timestamp", System.currentTimeMillis())
                                val log = com.example.data.model.WaistCircumferenceLog(
                                    id = existing?.id ?: 0L,
                                    patientEmail = patientEmail,
                                    doctorEmail = json.optString("doctorEmail", "").lowercase(Locale.ROOT).trim(),
                                    waistCm = json.optDouble("waistCm", 0.0),
                                    date = json.optString("date", com.example.data.model.WaistCircumferenceHelper.formatDateIso(timestamp)),
                                    weekKey = weekKey,
                                    notes = json.optString("notes", ""),
                                    timestamp = timestamp
                                )
                                dao.insertOrUpdateLog(log)
                                val userDao = NutriMonitorApp.database.userDao()
                                val patient = userDao.getUserDirect(patientEmail)
                                if (patient != null && timestamp >= patient.lastWaistTimestamp) {
                                    userDao.updateUser(patient.copy(latestWaistCm = log.waistCm, lastWaistTimestamp = timestamp))
                                }
                                Log.d(TAG, "Processed WAIST_SYNC for $patientEmail ($weekKey)")
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in WAIST_SYNC processing: ${e.message}")
                            }
                        }
                    }
                }
                "USER_SYNC" -> {
                    val email = json.optString("email", "").lowercase(Locale.ROOT).trim()
                    if (email.isBlank()) return
                    val name = json.optString("name", "User")
                    val role = json.optString("role", "PATIENT")
                    val passwordHash = json.optString("passwordHash", "password")
                    val clinicSpecialty = json.optString("clinicSpecialty", "")
                    val hospitalName = json.optString("hospitalName", "")
                    val approved = json.optBoolean("approved", role != "PATIENT")
                    val isSuspended = json.optBoolean("isSuspended", false)
                    val connectedDoctorEmail = json.optString("connectedDoctorEmail")
                    val isOnline = json.optBoolean("isOnline", false)
                    val dailySteps = json.optInt("dailySteps", 0)
                    val walkingTimeSeconds = json.optInt("walkingTimeSeconds", 0)
                    val sittingTimeSeconds = json.optInt("sittingTimeSeconds", 0)
                    val standingTimeSeconds = json.optInt("standingTimeSeconds", 0)
                    val joggingTimeSeconds = json.optInt("joggingTimeSeconds", 0)
                    val distanceKm = json.optDouble("distanceKm", 0.0)
                    val activityCalories = json.optInt("activityCalories", 0)
                    val mealsLoggedCount = json.optInt("mealsLoggedCount", 0)
                    val caloriesConsumed = json.optInt("caloriesConsumed", 0)
                    val waterIntakeMl = json.optInt("waterIntakeMl", 0)
                    val appointmentsCount = json.optInt("appointmentsCount", 0)
                    val prescriptionsCount = json.optInt("prescriptionsCount", 0)
                    val heightCm = json.optDouble("heightCm", 0.0).toFloat()
                    val weightKg = json.optDouble("weightKg", 0.0).toFloat()
                    val lastUpdatedTime = json.optLong("lastUpdatedTime", 0L)
                    val trackingEnabled = json.optBoolean("trackingEnabled", false)

                    // Specialized/hospital fields
                    val patientId = if (json.has("patientId") && !json.isNull("patientId")) json.optString("patientId") else null
                    val bloodGroup = if (json.has("bloodGroup") && !json.isNull("bloodGroup")) json.optString("bloodGroup") else null
                    val assignedHospitalEmail = if (json.has("assignedHospitalEmail") && !json.isNull("assignedHospitalEmail")) json.optString("assignedHospitalEmail") else null
                    val registrationDate = json.optLong("registrationDate", System.currentTimeMillis())
                    val hospitalType = if (json.has("hospitalType") && !json.isNull("hospitalType")) json.optString("hospitalType") else null
                    val registrationNumber = if (json.has("registrationNumber") && !json.isNull("registrationNumber")) json.optString("registrationNumber") else null
                    val licenseNumber = if (json.has("licenseNumber") && !json.isNull("licenseNumber")) json.optString("licenseNumber") else null
                    val address = if (json.has("address") && !json.isNull("address")) json.optString("address") else null
                    val state = if (json.has("state") && !json.isNull("state")) json.optString("state") else null
                    val country = if (json.has("country") && !json.isNull("country")) json.optString("country") else null
                    val pinCode = if (json.has("pinCode") && !json.isNull("pinCode")) json.optString("pinCode") else null
                    val phoneNumber = if (json.has("phoneNumber") && !json.isNull("phoneNumber")) json.optString("phoneNumber") else null
                    val website = if (json.has("website") && !json.isNull("website")) json.optString("website") else null
                    val adminName = if (json.has("adminName") && !json.isNull("adminName")) json.optString("adminName") else null
                    val adminPhone = if (json.has("adminPhone") && !json.isNull("adminPhone")) json.optString("adminPhone") else null
                    val languagePref = json.optString("languagePref", "en")

                    clientScope.launch(Dispatchers.IO) {
                        try {
                            val existingUser = NutriMonitorApp.database.userDao().getUserDirect(email)
                            val incomingGpaqTs = json.optLong("lastGpaqTimestamp", 0L)
                            val keepExistingGpaq = existingUser != null && existingUser.lastGpaqTimestamp > incomingGpaqTs
                            val incomingWaistTs = json.optLong("lastWaistTimestamp", 0L)
                            val keepExistingWaist = existingUser != null && existingUser.lastWaistTimestamp > incomingWaistTs
                            val userToSync = User(
                                email = email,
                                name = name,
                                role = role,
                                passwordHash = passwordHash,
                                clinicSpecialty = clinicSpecialty,
                                hospitalName = hospitalName,
                                approved = approved,
                                isSuspended = isSuspended,
                                connectedDoctorEmail = if (connectedDoctorEmail.isNotEmpty()) connectedDoctorEmail else null,
                                isOnline = isOnline,
                                dailySteps = dailySteps,
                                walkingTimeSeconds = walkingTimeSeconds,
                                sittingTimeSeconds = sittingTimeSeconds,
                                standingTimeSeconds = standingTimeSeconds,
                                joggingTimeSeconds = joggingTimeSeconds,
                                distanceKm = distanceKm,
                                activityCalories = activityCalories,
                                mealsLoggedCount = mealsLoggedCount,
                                caloriesConsumed = caloriesConsumed,
                                waterIntakeMl = waterIntakeMl,
                                appointmentsCount = appointmentsCount,
                                prescriptionsCount = prescriptionsCount,
                                heightCm = heightCm,
                                weightKg = weightKg,
                                lastUpdatedTime = lastUpdatedTime,
                                trackingEnabled = trackingEnabled,
                                age = json.optInt("age", 28),
                                gender = json.optString("gender", "Female"),
                                city = json.optString("city", "San Francisco"),
                                patientId = patientId,
                                bloodGroup = bloodGroup,
                                assignedHospitalEmail = assignedHospitalEmail,
                                registrationDate = registrationDate,
                                hospitalType = hospitalType,
                                registrationNumber = registrationNumber,
                                licenseNumber = licenseNumber,
                                address = address,
                                state = state,
                                country = country,
                                pinCode = pinCode,
                                phoneNumber = phoneNumber,
                                website = website,
                                adminName = adminName,
                                adminPhone = adminPhone,
                                languagePref = languagePref,
                                gpaqMetMinutesPerWeek = if (keepExistingGpaq) existingUser!!.gpaqMetMinutesPerWeek else json.optDouble("gpaqMetMinutesPerWeek", 0.0),
                                gpaqMeetsWho = if (keepExistingGpaq) existingUser!!.gpaqMeetsWho else json.optBoolean("gpaqMeetsWho", false),
                                gpaqCategory = if (keepExistingGpaq) existingUser!!.gpaqCategory else json.optString("gpaqCategory", "Not Assessed"),
                                gpaqAvgDailyActiveMins = if (keepExistingGpaq) existingUser!!.gpaqAvgDailyActiveMins else json.optDouble("gpaqAvgDailyActiveMins", 0.0),
                                gpaqSittingMinutesPerDay = if (keepExistingGpaq) existingUser!!.gpaqSittingMinutesPerDay else json.optInt("gpaqSittingMinutesPerDay", 0),
                                gpaqWorkPercent = if (keepExistingGpaq) existingUser!!.gpaqWorkPercent else json.optDouble("gpaqWorkPercent", 0.0),
                                gpaqTravelPercent = if (keepExistingGpaq) existingUser!!.gpaqTravelPercent else json.optDouble("gpaqTravelPercent", 0.0),
                                gpaqRecreationPercent = if (keepExistingGpaq) existingUser!!.gpaqRecreationPercent else json.optDouble("gpaqRecreationPercent", 0.0),
                                gpaqDidVigorous = if (keepExistingGpaq) existingUser!!.gpaqDidVigorous else json.optBoolean("gpaqDidVigorous", false),
                                lastGpaqTimestamp = if (keepExistingGpaq) existingUser!!.lastGpaqTimestamp else incomingGpaqTs,
                                latestWaistCm = if (keepExistingWaist) existingUser!!.latestWaistCm else json.optDouble("latestWaistCm", 0.0),
                                lastWaistTimestamp = if (keepExistingWaist) existingUser!!.lastWaistTimestamp else incomingWaistTs
                            )
                            NutriMonitorApp.database.userDao().insertUser(userToSync)
                            if (userToSync.role == "ADMIN") {
                                val prefs = NutriMonitorApp.instance.getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
                                prefs.edit()
                                    .putBoolean("admin_access_transferred", true)
                                    .putString("current_admin_email", email)
                                    .apply()
                                NutriMonitorApp.database.userDao().getAllUsersDirect().forEach { u ->
                                    if (u.role == "ADMIN" && u.email.lowercase(Locale.ROOT).trim() != email) {
                                        NutriMonitorApp.database.userDao().deleteUser(u.email)
                                    }
                                }
                            }
                            Log.d(TAG, "Processed USER_SYNC for $email")
                        } catch (e: Exception) {
                            Log.e(TAG, "Error in USER_SYNC processing: ${e.message}")
                        }
                    }
                }
                "USER_DELETE" -> {
                    val email = json.getString("email").lowercase(Locale.ROOT).trim()
                    if (email == "kthvthvinay@gmail.com" || email == "uditsatija2018@gmail.com") {
                        Log.d(TAG, "Ignoring USER_DELETE for protected administrator: $email")
                    } else {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                NutriMonitorApp.database.userDao().deleteUser(email)
                                Log.d(TAG, "Processed USER_DELETE for $email")
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in USER_DELETE processing: ${e.message}")
                            }
                        }
                    }
                }
                "FOOD_SYNC" -> {
                    val id = json.optLong("id", System.currentTimeMillis())
                    val patientEmail = json.optString("patientEmail", "").lowercase(Locale.ROOT).trim()
                    val foodName = json.optString("foodName", "Food")
                    val quantity = json.optDouble("quantity", 100.0)
                    val unit = json.optString("unit", "grams")
                    val calories = json.optDouble("calories", 0.0)
                    val carbs = json.optDouble("carbs", 0.0)
                    val protein = json.optDouble("protein", 0.0)
                    val fat = json.optDouble("fat", 0.0)
                    val fiber = json.optDouble("fiber", 0.0)
                    val timestamp = json.optLong("timestamp", System.currentTimeMillis())
                    val mealType = json.optString("mealType", "Meal")
                    val isLate = json.optBoolean("isLate", false)

                    if (patientEmail.isNotBlank()) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                val log = FoodLog(
                                    id = id,
                                    patientEmail = patientEmail,
                                    foodName = foodName,
                                    quantity = quantity,
                                    unit = unit,
                                    calories = calories,
                                    carbs = carbs,
                                    protein = protein,
                                    fat = fat,
                                    fiber = fiber,
                                    timestamp = timestamp,
                                    mealType = mealType,
                                    isLate = isLate,
                                    isSynced = true
                                )
                                NutriMonitorApp.database.foodLogDao().insertLog(log)
                                Log.d(TAG, "Processed FOOD_SYNC for log ID $id from $patientEmail")
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in FOOD_SYNC processing: ${e.message}")
                            }
                        }
                    }
                }
                "FOOD_DELETE" -> {
                    val id = json.optLong("id", 0L)
                    if (id != 0L) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                NutriMonitorApp.database.foodLogDao().deleteLog(id)
                                Log.d(TAG, "Processed FOOD_DELETE for log ID $id")
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in FOOD_DELETE processing: ${e.message}")
                            }
                        }
                    }
                }
                "ADMIN_REQ_SYNC" -> {
                    val id = json.optLong("id", System.currentTimeMillis())
                    val doctorEmail = json.optString("doctorEmail", "")
                    val doctorName = json.optString("doctorName", "")
                    val requestType = json.optString("requestType", "GENERAL")
                    val description = json.optString("description", "")
                    val status = json.optString("status", "PENDING")
                    val timestamp = json.optLong("timestamp", System.currentTimeMillis())

                    clientScope.launch(Dispatchers.IO) {
                        try {
                            val request = com.example.data.model.AdminRequest(
                                id = id,
                                doctorEmail = doctorEmail,
                                doctorName = doctorName,
                                requestType = requestType,
                                description = description,
                                status = status,
                                timestamp = timestamp
                            )
                            NutriMonitorApp.database.adminRequestDao().insertAdminRequest(request)
                            Log.d(TAG, "Processed ADMIN_REQ_SYNC for request ID $id")

                            // Show notification if admin
                            val myUser = NutriMonitorApp.database.userDao().getUserDirect(myEmail)
                            if (myUser?.role == "ADMIN" && status == "PENDING") {
                                NotificationHelper.showNotification(
                                    context = NutriMonitorApp.instance,
                                    title = "New Doctor Request",
                                    body = "$doctorName has requested $requestType support."
                                )
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error in ADMIN_REQ_SYNC processing: ${e.message}")
                        }
                    }
                }
                "ADMIN_REQ_DELETE" -> {
                    val id = json.optLong("id", 0L)
                    if (id != 0L) {
                        clientScope.launch(Dispatchers.IO) {
                            try {
                                NutriMonitorApp.database.adminRequestDao().deleteAdminRequest(id)
                                Log.d(TAG, "Processed ADMIN_REQ_DELETE for request ID $id")
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in ADMIN_REQ_DELETE processing: ${e.message}")
                            }
                        }
                    }
                }
                "WIPE_ALL_ACCOUNTS" -> {
                    clientScope.launch(Dispatchers.IO) {
                        try {
                            appRepo.clearAllRegisteredAccounts()
                            Log.d(TAG, "Processed WIPE_ALL_ACCOUNTS: Wiped local database")
                        } catch (e: Exception) {
                            Log.e(TAG, "Error in WIPE_ALL_ACCOUNTS processing: ${e.message}")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error matching synchronized dynamic packet: ${e.message}")
        }
    }


}
