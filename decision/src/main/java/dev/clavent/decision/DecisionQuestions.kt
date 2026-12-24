package dev.clavent.decision

/**
 * Every model-facing wording of ADR-0037 in one place (TypeSafe guidance: one judgment per question, concrete,
 * yes/no described as situations). Screen text never appears here: questions point at paths in the state, and the
 * state travels as untrusted data.
 */
object DecisionQuestions {
    const val FILTER_PREFIX = "need_"
    const val LOADING = "loading"
    const val OVERLAY = "overlay"
    const val LOGIN = "login"
    const val ERROR = "error"
    const val TAP_CHOICE = "tap_target"
    const val TAP_ANY = "tap_any"
    const val INTENT = "phone_action"
    const val ROUTE = "route"
    const val ROUTE_ANY = "route_any"

    fun filter(
        index: Int,
        elementKey: String,
    ) = Noul(
        "$FILTER_PREFIX$index",
        "Does the user need `$elementKey` to carry out `request`?",
        yes = "The user would read, tap or type into `$elementKey` while doing `request`.",
        no = "`$elementKey` is unrelated to `request`, such as an advert, a footer link or another section of the app.",
    )

    val screenState: List<Noul> =
        listOf(
            Noul(
                LOADING,
                "Is the app in `elements` still loading its content?",
                yes = "The screen shows a spinner, a placeholder or a \"loading\" text instead of its content.",
                no = "The screen shows its finished content.",
            ),
            Noul(
                OVERLAY,
                "Does a window cover the app in `elements`?",
                yes = "An advert, a rating request, a cookie notice or a permission dialog sits on top of the app.",
                no = "The app's own screen is shown with nothing on top of it.",
            ),
            Noul(
                LOGIN,
                "Does the app in `elements` ask the user to sign in?",
                yes = "The screen asks for an account, a password or a sign-in before it shows anything else.",
                no = "The app shows its content without asking for a sign-in.",
            ),
            Noul(
                ERROR,
                "Does `elements` show an error message?",
                yes = "The screen says something failed, such as no connection, an error code or \"try again\".",
                no = "The screen shows no message about a failure.",
            ),
        )

    fun tap(candidateKeys: List<String>) =
        listOf(
            Choice(
                TAP_CHOICE,
                "Which element in `candidates` is the one `description` refers to?",
                candidateKeys.associateWith { "The element at `candidates.$it`." },
            ),
            Noul(
                TAP_ANY,
                "Does any element in `candidates` match `description`?",
                yes = "One of the elements in `candidates` is the thing `description` names.",
                no = "None of the elements in `candidates` is what `description` names.",
            ),
        )

    fun routes(keys: List<String>) =
        listOf(
            Choice(
                ROUTE,
                "Which saved route in `routes` does what `message` asks, up to the point where text is typed?",
                keys.associateWith { "The route at `routes.$it`." },
            ),
            Noul(
                ROUTE_ANY,
                "Does any saved route in `routes` lead to the screen `message` needs?",
                yes = "One route opens exactly the app screen `message` is about.",
                no = "`message` needs another person, chat, setting or page than every route in `routes` opens.",
            ),
        )

    val intent =
        Noul(
            INTENT,
            "Does `message` need any assistant tool, or any of the user's own data, to answer or to act?",
            yes =
                "Yes when answering or doing `message` may need any of these: the phone, its screen, an app, " +
                    "notifications, SMS or calls; the user's own data such as calendar, reminders, budget, health, " +
                    "sports, futures, memory, files or mini apps; creating or changing an automation, a reminder or " +
                    "a schedule; web search or browsing; or files or code. A question about the user's own data, or " +
                    "a job phrased as a question, counts here.",
            no =
                "Only pure small talk, thanks or greetings, an opinion, or a general knowledge question that " +
                    "needs no tool and no personal data.",
        )
}
