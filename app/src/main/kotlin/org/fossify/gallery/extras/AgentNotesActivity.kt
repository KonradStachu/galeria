package org.fossify.gallery.extras

import android.os.Bundle
import org.fossify.commons.extensions.beVisible
import org.fossify.gallery.R

/** Messages and questions from the agent. Empty until the agent itself is added. */
class AgentNotesActivity : ExtrasListActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding.extrasToolbar.setTitle(R.string.agent_notes)
        binding.extrasPlaceholder.setText(R.string.agent_notes_empty)
        binding.extrasPlaceholder.beVisible()
    }
}
