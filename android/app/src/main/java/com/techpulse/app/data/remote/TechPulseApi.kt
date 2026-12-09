package com.techpulse.app.data.remote

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** Versioned REST API of the TechPulse backend. Every call carries a Firebase ID token (see [AuthInterceptor]). */
interface TechPulseApi {
    @POST("v1/auth/session")
    suspend fun session(): SessionDto

    @GET("v1/meta")
    suspend fun meta(): MetaDto

    @GET("v1/preferences")
    suspend fun preferences(): PreferencesDto

    @PUT("v1/preferences")
    suspend fun savePreferences(@Body prefs: PreferencesDto): PreferencesDto

    @POST("v1/devices")
    suspend fun registerDevice(@Body body: DeviceRegistration)

    @POST("v1/devices/test-push")
    suspend fun testPush(): TestPushResult

    @POST("v1/devices/unregister")
    suspend fun unregisterDevice(@Body body: DeviceRegistration)

    @GET("v1/sync")
    suspend fun sync(@Query("cursor") cursor: Long, @Query("limit") limit: Int = 200): SyncResponse

    @GET("v1/notifications/{id}")
    suspend fun notification(@Path("id") id: Long): NotificationDto

    @PATCH("v1/notifications/{id}")
    suspend fun patchNotification(@Path("id") id: Long, @Body patch: NotificationPatch): NotificationDto

    @POST("v1/notifications/state")
    suspend fun pushState(@Body batch: StateChangeBatch): StateChangeResult

    @POST("v1/notifications/{id}/ack")
    suspend fun ack(@Path("id") id: Long, @Body body: DeliveryAck)
}
