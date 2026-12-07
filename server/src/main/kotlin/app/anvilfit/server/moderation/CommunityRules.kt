// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.moderation

import kotlinx.serialization.Serializable

/**
 * The rules people agree to before writing to each other (comments, messages, announcements), as
 * app stores require for user-generated content. Each server ships [DEFAULT_COMMUNITY_RULES] and
 * admins can replace it. [changedAt] (an ISO instant) moves only when an admin asks everyone to
 * agree again, so fixing a typo doesn't.
 */
@Serializable
data class RulesSettings(val text: String? = null, val changedAt: String? = null)

@Serializable
data class CommunityRulesView(val text: String, val isDefault: Boolean, val changedAt: String?)

@Serializable
data class RulesUpdate(val text: String? = null, val askAgain: Boolean = false)

fun RulesSettings.view() = CommunityRulesView(text ?: DEFAULT_COMMUNITY_RULES, text == null, changedAt)

class RulesNotAcceptedException : Exception("agree to the community rules first: they're on your Account page")

const val MAX_RULES_LENGTH = 10_000

val DEFAULT_COMMUNITY_RULES = """
These rules apply to everything you write here: comments, messages and announcements.

- **Be respectful.** No harassment, bullying, threats or hate, and nothing that attacks anyone for who they are.
- **Keep it suitable for a gym.** No sexual content, graphic violence, or anything illegal.
- **No spam.** No advertising, scams or chain messages.
- **Respect privacy.** Don't share other people's personal details or photos without their permission.
- **Be yourself.** Don't pretend to be someone else.
- **Advice here isn't medical advice.** If someone may be at risk of harm, contact local emergency services.

If something breaks these rules, use **Report** on it. You can block anyone at any time. The server's admins can remove what breaks the rules and disable the accounts that wrote it.
""".trim()
