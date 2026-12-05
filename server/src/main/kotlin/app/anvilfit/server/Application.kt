// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.sync.PushRequest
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
    val accounts = Accounts(dataSource, config.registrationOpen, config.tokenLifetime)
    val sync = SyncRepository(dataSource)

    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(StatusPages) {
        exception<AccountException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<BadRequestException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorResponse("malformed request")) }
        exception<SerializationException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorResponse("malformed request")) }
    }
    install(Authentication) {
        bearer("api") {
            authenticate { credential -> accounts.verify(credential.token) }
        }
    }

    routing {
        get("/health") { call.respond(mapOf("status" to "ok")) }

        route("/api/v1") {
            post("/auth/register") {
                val req = call.receive<RegisterRequest>()
                val id = accounts.register(req.email, req.password, req.displayName)
                call.respond(HttpStatusCode.Created, RegisterResponse(id.toString()))
            }
            post("/auth/login") {
                val req = call.receive<LoginRequest>()
                val token = accounts.login(req.email, req.password, req.deviceLabel)
                if (token == null) call.respond(HttpStatusCode.Unauthorized, ErrorResponse("invalid email or password"))
                else call.respond(token)
            }

            authenticate("api") {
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
