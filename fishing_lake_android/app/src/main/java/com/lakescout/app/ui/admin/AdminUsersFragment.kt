package com.lakescout.app.ui.admin

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lakescout.app.R
import com.lakescout.app.network.models.AdminUserItem
import com.lakescout.app.utils.SessionManager
import com.lakescout.app.utils.UserRole
import kotlinx.coroutines.launch

class AdminUsersFragment : Fragment(R.layout.fragment_admin_users) {

    private lateinit var viewModel: AdminUsersViewModel
    private val sessionManager by lazy { SessionManager(requireContext()) }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[AdminUsersViewModel::class.java]

        val currentUserId = sessionManager.getCurrentSession()?.userId
        val progressBar = view.findViewById<ProgressBar>(R.id.pb_admin_users)
        val recyclerView = view.findViewById<RecyclerView>(R.id.rv_admin_users)

        view.findViewById<ImageButton>(R.id.btn_admin_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        val adapter = AdminUsersAdapter(
            currentUserId = currentUserId,
            onChangeRole = { user -> showRolePickerDialog(user) },
            onToggleActive = { user ->
                viewModel.updateUser(userId = user.userId, isActive = !user.isActive)
            }
        )
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.users.collect { list ->
                        adapter.submitList(list)
                    }
                }
                launch {
                    viewModel.isLoading.collect { loading ->
                        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is AdminUiEvent.ToastMessage -> Toast.makeText(
                                requireContext(),
                                event.text,
                                Toast.LENGTH_SHORT
                            ).show()

                            is AdminUiEvent.ErrorMessage -> Toast.makeText(
                                requireContext(),
                                event.text,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }

        viewModel.loadUsers()
    }

    private fun showRolePickerDialog(user: AdminUserItem) {
        val roles = arrayOf(
            UserRole.USER.apiValue,
            UserRole.OWNER.apiValue,
            UserRole.ADMIN.apiValue
        )
        val labels = arrayOf(
            getString(R.string.profile_role_user),
            getString(R.string.profile_role_owner),
            getString(R.string.profile_role_admin)
        )
        val currentIndex = roles.indexOf(user.role).coerceAtLeast(0)
        var selectedIndex = currentIndex

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.admin_role_dialog_title, user.username))
            .setSingleChoiceItems(labels, currentIndex) { _, which ->
                selectedIndex = which
            }
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val newRole = roles[selectedIndex]
                if (newRole != user.role) {
                    viewModel.updateUser(userId = user.userId, role = newRole)
                }
            }
            .show()
    }

    private class AdminUsersAdapter(
        private val currentUserId: Long?,
        private val onChangeRole: (AdminUserItem) -> Unit,
        private val onToggleActive: (AdminUserItem) -> Unit
    ) : RecyclerView.Adapter<AdminUsersAdapter.UserViewHolder>() {

        private var items: List<AdminUserItem> = emptyList()

        fun submitList(newItems: List<AdminUserItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UserViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_admin_user, parent, false)
            return UserViewHolder(view)
        }

        override fun onBindViewHolder(holder: UserViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        inner class UserViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val tvUsername: TextView = itemView.findViewById(R.id.tv_item_username)
            private val tvEmail: TextView = itemView.findViewById(R.id.tv_item_email)
            private val tvRole: TextView = itemView.findViewById(R.id.tv_item_role)
            private val tvMeta: TextView = itemView.findViewById(R.id.tv_item_meta)
            private val rowActions: View = itemView.findViewById(R.id.row_admin_actions)
            private val btnRole: MaterialButton = itemView.findViewById(R.id.btn_change_role)
            private val btnToggleActive: MaterialButton =
                itemView.findViewById(R.id.btn_toggle_active)

            fun bind(user: AdminUserItem) {
                val ctx = itemView.context
                val isSelf = user.userId == currentUserId

                tvUsername.text = if (isSelf) {
                    ctx.getString(R.string.admin_self_label, user.username)
                } else {
                    user.username
                }
                tvEmail.text = user.email
                tvRole.text = when (user.role) {
                    UserRole.ADMIN.apiValue -> ctx.getString(R.string.profile_role_admin)
                    UserRole.OWNER.apiValue -> ctx.getString(R.string.profile_role_owner)
                    else -> ctx.getString(R.string.profile_role_user)
                }

                val statusText = if (user.isActive) {
                    ctx.getString(R.string.admin_status_active)
                } else {
                    ctx.getString(R.string.admin_status_suspended)
                }
                tvMeta.text = ctx.getString(
                    R.string.admin_user_meta,
                    statusText,
                    user.ownedLakesCount
                )

                if (isSelf) {
                    rowActions.visibility = View.GONE
                } else {
                    rowActions.visibility = View.VISIBLE
                    btnRole.setOnClickListener { onChangeRole(user) }
                    btnToggleActive.text = if (user.isActive) {
                        ctx.getString(R.string.admin_suspend)
                    } else {
                        ctx.getString(R.string.admin_activate)
                    }
                    btnToggleActive.setOnClickListener { onToggleActive(user) }
                }
            }
        }
    }
}
