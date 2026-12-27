// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import app.anvilfit.server.auth.UserPrincipal
import app.anvilfit.server.auth.UserSummary
import app.anvilfit.server.coach.CoachedMember
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.comments.CommentView
import app.anvilfit.server.comments.ConversationView
import app.anvilfit.server.comments.InboxThread
import app.anvilfit.server.groupchat.ChatMessage
import app.anvilfit.server.groupchat.ChatPage
import app.anvilfit.server.groupchat.ChatSummary

/** Resolve only the people in this response, in one query as the signed-in reader (even when viewing a member). */
internal class PictureVersions(private val media: MediaStore, private val reader: UserPrincipal) {
    private fun versions(ids: List<String>) = media.versions(ids, reader.userId, reader.isAdmin)

    fun own() = versions(listOf(reader.userId.toString()))[reader.userId.toString()]

    fun people(rows: List<PersonRef>): List<PersonRef> {
        val ids = versions(rows.map { it.id })
        return rows.map { it.copy(picture = ids[it.id]) }
    }

    fun users(rows: List<UserSummary>): List<UserSummary> {
        val ids = versions(rows.map { it.id })
        return rows.map { it.copy(picture = ids[it.id]) }
    }

    fun members(rows: List<CoachedMember>): List<CoachedMember> {
        val ids = versions(rows.map { it.id })
        return rows.map { it.copy(picture = ids[it.id]) }
    }

    private fun CommentView.withPicture(ids: Map<String, String>) =
        copy(author = author?.let { it.copy(picture = ids[it.id]) })

    fun comments(rows: List<CommentView>): List<CommentView> {
        val ids = versions(rows.mapNotNull { it.author?.id })
        return rows.map { it.withPicture(ids) }
    }

    fun conversations(rows: List<ConversationView>): List<ConversationView> {
        val ids = versions(rows.flatMap { listOfNotNull(it.with.id, it.last?.author?.id) })
        return rows.map { it.copy(with = it.with.copy(picture = ids[it.with.id]), last = it.last?.withPicture(ids)) }
    }

    fun inbox(rows: List<InboxThread>): List<InboxThread> {
        val ids = versions(rows.flatMap { listOfNotNull(it.member.id, it.latest.author?.id) })
        return rows.map { it.copy(member = it.member.copy(picture = ids[it.member.id]), latest = it.latest.withPicture(ids)) }
    }

    private fun ChatSummary.withPictures(ids: Map<String, String>) =
        copy(coaches = coaches.map { it.copy(picture = ids[it.id]) })

    fun chats(rows: List<ChatSummary>): List<ChatSummary> {
        val ids = versions(rows.flatMap { chat -> chat.coaches.map { it.id } })
        return rows.map { it.withPictures(ids) }
    }

    fun chat(page: ChatPage): ChatPage {
        val ids = versions(buildList {
            page.chat.coaches.forEach { add(it.id) }
            for (post in page.posts) {
                add(post.author.id)
                post.comments.forEach { add(it.author.id) }
            }
        })
        fun withPictures(m: ChatMessage): ChatMessage =
            m.copy(author = m.author.copy(picture = ids[m.author.id]), comments = m.comments.map(::withPictures))
        return page.copy(chat = page.chat.withPictures(ids), posts = page.posts.map(::withPictures))
    }
}
