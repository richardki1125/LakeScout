package com.lakescout.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.FragmentManager
import com.lakescout.app.ui.admin.AdminUsersFragment
import com.lakescout.app.ui.auth.LoginFragment
import com.lakescout.app.ui.auth.RegisterFragment
import com.lakescout.app.ui.auth.ResetPasswordFragment
import com.lakescout.app.ui.map.MapFragment

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (savedInstanceState == null) {
            val start = intent.getStringExtra(EXTRA_START_DESTINATION)
            if (start == SplashDestination.MAP.name) {
                openMap()
            } else {
                openLogin()
            }
        }
    }

    fun openLogin() {
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, LoginFragment())
            .commit()
    }

    fun openRegister() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, RegisterFragment())
            .addToBackStack("register")
            .commit()
    }

    fun openResetPassword(prefillEmail: String? = null) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, ResetPasswordFragment.newInstance(prefillEmail))
            .addToBackStack("reset_password")
            .commit()
    }

    fun openMap() {
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, MapFragment())
            .commit()
    }

    fun openAdminUsers() {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, AdminUsersFragment())
            .addToBackStack("admin_users")
            .commit()
    }

    companion object {
        const val EXTRA_START_DESTINATION = "start_destination"
    }
}
