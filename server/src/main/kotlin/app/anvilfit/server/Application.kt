// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.sync.PushRequest
import app.anvilfit.server.admin.InstanceSettings
import app.anvilfit.server.admin.InstanceSettingsRepository
import app.anvilfit.server.auth.AccountException
import app.anvilfit.server.auth.Accounts
import app.anvilfit.server.auth.UserPrincipal
import app.anvilfit.server.sync.SyncRepository
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.auth.principal
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.application.ApplicationCall
import app.anvilfit.core.model.NutrientCatalog
import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.dashboard.DashboardService
import app.anvilfit.server.dashboard.RecordQueries
import app.anvilfit.server.settings.SettingsRepository
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import app.anvilfit.server.account.AccountTransfer
import app.anvilfit.server.account.ImportException
import app.anvilfit.server.account.ImportOptions
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondOutputStream
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.ktor.server.http.content.staticFiles
import java.io.File
import kotlin.time.Instant
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import javax.sql.DataSource

@Serializable
data class RegisterRequest(val email: String, val password: String, val displayName: String = "")

@Serializable
data class RegisterResponse(val userId: String)

@Serializable
data class LoginRequest(val email: String, val password: String, val deviceLabel: String = "unknown")

@Serializable
data class MeResponse(val userId: String, val email: String, val isAdmin: Boolean)

@Serializable
data class ErrorResponse(val error: String)

fun Application.anvilfit(config: Config, dataSource: DataSource) {
    val instance = InstanceSettingsRepository(dataSource, InstanceSettings(registrationOpen = config.registrationOpen))
    val accounts = Accounts(dataSource, { instance.get().registrationOpen }, config.tokenLifetime)
    val sync = SyncRepository(dataSource)
    val settingsRepo = SettingsRepository(dataSource)
    val queries = RecordQueries(dataSource)
    val dashboard = DashboardService(queries, settingsRepo)
    val transfer = AccountTransfer(dataSource, sync, settingsRepo)

    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(StatusPages) {
        exception<AccountException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<BadRequestException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorResponse("malformed request")) }
        exception<SerializationException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorResponse("malformed request")) }
        exception<ImportException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "import failed")) }
        exception<ForbiddenException> { call, e -> call.respond(HttpStatusCode.Forbidden, ErrorResponse(e.message ?: "forbidden")) }
        exception<IllegalArgumentException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "invalid request")) }
    }
    install(Authentication) {
        bearer("api") {
            authenticate { credential -> accounts.verify(credential.token) }
        }
    }

    routing {
        get("/health") { call.respond(mapOf("status" to "ok")) }

        // The web app: a single-page app with hash routing, so only index.html and its assets are needed.
        config.webDir?.let(::File)?.takeIf { it.isDirectory }?.let { dir ->
            staticFiles("/", dir) { default("index.html") }
        }

        route("/api/v1") {
            post("/auth/register") {
                val req = call.receive<RegisterRequest>()
                val id = accounts.register(req.email, req.password, req.displayName)
                call.respond(HttpStatusCode.Created, RegisterResponse(id.toString()))
            }
            // The nutrient list clients use for forms and totals (one source: core's NutrientCatalog).
            get("/meta/nutrients") { call.respond(NutrientCatalog.all) }
            // Lets the sign-in page show or hide "Create account".
            get("/auth/registration") {
                val noUsers = accounts.noUsersYet()
                call.respond(RegistrationStatus(open = noUsers || instance.get().registrationOpen, firstUser = noUsers))
            }
            post("/auth/login") {
                val req = call.receive<LoginRequest>()
                val token = accounts.login(req.email, req.password, req.deviceLabel)
                if (token == null) call.respond(HttpStatusCode.Unauthorized, ErrorResponse("invalid email or password"))
                else call.respond(token)
            }

            authenticate("api") {
                post("/auth/logout") {
                    call.request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")?.let(accounts::revoke)
                    call.respond(HttpStatusCode.NoContent)
                }
                route("/admin") {
                    get("/settings") {
                        call.requireAdmin()
                        call.respond(instance.get())
                    }
                    put("/settings") {
                        val p = call.requireAdmin()
                        val s = call.receive<InstanceSettings>()
                        instance.put(s, p.userId)
                        call.respond(instance.get())
                    }
                    get("/users") {
                        call.requireAdmin()
                        call.respond(accounts.listUsers())
                    }
                }
                get("/me") {
                    val p = call.principal<UserPrincipal>()!!
                    call.respond(MeResponse(p.userId.toString(), p.email, p.isAdmin))
                }
                get("/sync/changes") {
                    val p = call.principal<UserPrincipal>()!!
                    val since = call.request.queryParameters["since"]?.toLongOrNull() ?: 0L
                    val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 500
                    call.respond(sync.pull(p.userId, since, limit))
                }
                get("/settings") {
                    call.respond(settingsRepo.get(call.principal<UserPrincipal>()!!.userId))
                }
                put("/settings") {
                    val p = call.principal<UserPrincipal>()!!
                    val settings = call.receive<UserSettings>()
                    settings.validationError()?.let { throw IllegalArgumentException(it) }
                    settingsRepo.put(p.userId, settings)
                    call.respond(settings)
                }
                get("/dashboard/day") {
                    val p = call.principal<UserPrincipal>()!!
                    val date = call.request.queryParameters["date"]?.let(LocalDate::parse)
                        ?: Clock.System.now().toLocalDateTime(TimeZone.of(settingsRepo.get(p.userId).timeZone)).date
                    call.respond(dashboard.day(p.userId, date))
                }
                get("/energy/days") {
                    val p = call.principal<UserPrincipal>()!!
                    val from = LocalDate.parse(call.requireParam("from"))
                    val to = LocalDate.parse(call.requireParam("to"))
                    call.respond(dashboard.energyDays(p.userId, from, to))
                }
                get("/hr/timeline") {
                    val p = call.principal<UserPrincipal>()!!
                    val from = Instant.parse(call.requireParam("from"))
                    val to = Instant.parse(call.requireParam("to"))
                    call.respond(dashboard.hrTimeline(p.userId, from, to))
                }
                get("/records") {
                    val p = call.principal<UserPrincipal>()!!
                    val kinds = call.requireParam("kinds").split(',').map { it.trim() }
                    require(kinds.all { it in RecordKinds.ALL }) { "unknown kind" }
                    val from = Instant.parse(call.requireParam("from"))
                    val to = Instant.parse(call.requireParam("to"))
                    call.respond(queries.inRange(p.userId, kinds, from, to, limit = 5000))
                }
                get("/account/export") {
                    val p = call.principal<UserPrincipal>()!!
                    val date = Clock.System.now().toLocalDateTime(TimeZone.UTC).date
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "anvilfit-export-$date.zip").toString(),
                    )
                    call.respondOutputStream(ContentType.Application.Zip) {
                        withContext(Dispatchers.IO) { transfer.export(p.userId, this@respondOutputStream) }
                    }
                }
                post("/account/import/preview") {
                    val body = call.receiveChannel().toInputStream()
                    call.respond(withContext(Dispatchers.IO) { transfer.preview(body) })
                }
                post("/account/import") {
                    val p = call.principal<UserPrincipal>()!!
                    val q = call.request.queryParameters
                    val options = ImportOptions(
                        kinds = call.requireParam("kinds").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
                        since = q["since"]?.takeIf { it.isNotBlank() }?.let(LocalDate::parse),
                        includeSettings = q["settings"]?.toBooleanStrictOrNull() ?: false,
                    )
                    val body = call.receiveChannel().toInputStream()
                    call.respond(withContext(Dispatchers.IO) { transfer.import(p.userId, body, options) })
                }
                post("/sync/changes") {
                    val p = call.principal<UserPrincipal>()!!
                    val req = call.receive<PushRequest>()
                    if (req.changes.size > SyncRepository.MAX_PAGE) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("at most ${SyncRepository.MAX_PAGE} changes per push"))
                        return@post
                    }
                    call.respond(sync.push(p.userId, "user:${p.userId}", req.changes))
                }
            }
        }
    }
}

class ForbiddenException(message: String) : Exception(message)

@Serializable
data class RegistrationStatus(val open: Boolean, val firstUser: Boolean)

private fun ApplicationCall.requireAdmin(): UserPrincipal {
    val p = principal<UserPrincipal>()!!
    if (!p.isAdmin) throw ForbiddenException("admins only")
    return p
}

private fun ApplicationCall.requireParam(name: String): String =
    request.queryParameters[name] ?: throw IllegalArgumentException("missing query parameter '$name'")
