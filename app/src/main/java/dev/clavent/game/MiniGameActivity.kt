package dev.clavent.game

import android.app.NativeActivity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dev.clavent.tools.miniapp.MiniAppManifests

/**
 * A mini game, drawn by Marrow (native/beyin/oyun) from the game's own text file. It runs in a process of its own: a game
 * that breaks closes itself and nothing else, and it holds no key, store or service of Clavent.
 */
class MiniGameActivity : NativeActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val id = intent.getStringExtra(ID).orEmpty()
        // The native side reads the path before the first picture; a name that is no app's name leaves it without a game.
        if (MiniAppManifests.validId(id)) {
            System.loadLibrary("clavent_game")
            stem(GameFiles(filesDir, id).stem.path)
        }
        super.onCreate(savedInstanceState)
    }

    private external fun stem(path: String)

    companion object {
        const val PROCESS = "game"
        private const val ID = "id"

        fun intent(
            context: Context,
            id: String,
        ): Intent = Intent(context, MiniGameActivity::class.java).putExtra(ID, id)
    }
}
