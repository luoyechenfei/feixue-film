package com.feixue.tv

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.feixue.tv.player.SourceAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import com.feixue.tv.data.source.SourceManager
import com.feixue.tv.databinding.ActivityUserCenterBinding

class UserCenterActivity : ComponentActivity() {
    private var sourceLoginDialog: AlertDialog? = null
    private var loginPush: com.feixue.tv.search.QrPushServer? = null

    override fun onStop() {
        loginPush?.stop()
        loginPush = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityUserCenterBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.sourceName.text = getString(R.string.user_center_source, SourceManager.active().name)
        binding.backButton.setOnClickListener { finish() }
        var detailsJob: kotlinx.coroutines.Job? = null
        fun updateAccount() {
            detailsJob?.cancel()
            val account = SourceAccount.profile
            binding.accountTitle.text = account?.nick_name?.takeIf { it.isNotBlank() }
                ?: account?.user_name ?: "未登录"
            binding.sourceName.text = account?.group_name?.takeIf { it.isNotBlank() }
                ?: getString(R.string.user_center_source, SourceManager.active().name)
            val visibility = if (account == null) android.view.View.GONE else android.view.View.VISIBLE
            binding.memberDetails.visibility = visibility
            binding.memberSummary.visibility = visibility
            if (account != null) {
                val expiration = account.vip_expire_time?.takeIf { it > 0 }?.let {
                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                        .format(java.util.Date(it * 1000))
                } ?: "未设置"
                fun render(site: Map<String, String>) {
                    binding.usernameValue.text = account.user_name.orEmpty()
                    binding.nicknameValue.text = account.nick_name?.takeIf { it.isNotBlank() } ?: "未设置"
                    binding.expirationValue.text = expiration
                    binding.registrationValue.text = site["注册时间"] ?: "暂未获取"
                    binding.loginIpValue.text = site["登陆IP"] ?: "暂未获取"
                    binding.loginTimeValue.text = site["登陆时间"] ?: "暂未获取"
                    binding.pointsValue.text = account.points?.let {
                        java.text.NumberFormat.getIntegerInstance(java.util.Locale.CHINA).format(it)
                    } ?: "暂未获取"
                }
                render(emptyMap())
                detailsJob = lifecycleScope.launch {
                    try {
                        val site = SourceAccount.memberDetails()
                        if (SourceAccount.profile === account) render(site)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        if (SourceAccount.profile == null) updateAccount()
                    }
                }
            }
            binding.loginButton.text = if (account == null) getString(R.string.user_center_login) else "退出源站账号"
        }
        updateAccount()
        binding.loginButton.setOnClickListener {
            if (SourceAccount.profile == null) {
                showSourceLogin(::updateAccount)
            } else {
                SourceAccount.logout()
                updateAccount()
            }
        }
        binding.editNicknameButton.setOnClickListener { showMemberEdit(false, ::updateAccount) }
        binding.changePasswordButton.setOnClickListener { showMemberEdit(true, ::updateAccount) }
        binding.signButton.setOnClickListener {
            if (SourceAccount.profile == null) {
                showSourceLogin(::updateAccount)
                return@setOnClickListener
            }
            binding.signButton.isEnabled = false
            lifecycleScope.launch {
                try {
                    val message = SourceAccount.dailySign()
                    android.widget.Toast.makeText(this@UserCenterActivity, message, android.widget.Toast.LENGTH_LONG).show()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.widget.Toast.makeText(this@UserCenterActivity, error.message ?: "源站签到失败", android.widget.Toast.LENGTH_LONG).show()
                } finally {
                    updateAccount()
                    binding.signButton.isEnabled = true
                }
            }
        }
        binding.historyButton.setOnClickListener { startActivity(Intent(this, HistoryActivity::class.java)) }
        binding.favoritesButton.setOnClickListener { startActivity(Intent(this, FavoritesActivity::class.java)) }
        listOf(binding.backButton, binding.loginButton, binding.editNicknameButton, binding.changePasswordButton, binding.signButton, binding.historyButton, binding.favoritesButton).forEach {
            it.installFocusTrail()
        }
        if (intent.getBooleanExtra(EXTRA_FOCUS_LOGIN, false)) binding.loginButton.requestFocus()
    }

    private fun showMemberEdit(changePassword: Boolean, onSaved: () -> Unit) {
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
        }
        val labels = if (changePassword) listOf("原密码", "新密码", "确认新密码") else listOf("昵称")
        val inputs = labels.map { label ->
            EditText(this).apply {
                hint = label
                isSingleLine = true
                if (changePassword) {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
                } else setText(SourceAccount.profile?.nick_name.orEmpty())
                fields.addView(this)
            }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (changePassword) "修改密码" else "修改昵称")
            .setView(fields)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .show()
        val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        save.setOnClickListener {
            val values = inputs.map { it.text.toString() }
            if (changePassword && (values.any { it.isBlank() } || values[1] != values[2])) {
                inputs.last().error = "请填全密码并确认两次新密码一致"
                return@setOnClickListener
            }
            save.isEnabled = false
            lifecycleScope.launch {
                try {
                    if (changePassword) SourceAccount.updateMember(passwords = Triple(values[0], values[1], values[2]))
                    else SourceAccount.updateMember(nickname = values.first().trim())
                    onSaved()
                    dialog.dismiss()
                    android.widget.Toast.makeText(this@UserCenterActivity,
                        if (changePassword) "密码已修改，请重新登录" else "昵称已保存",
                        android.widget.Toast.LENGTH_LONG).show()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (dialog.isShowing) inputs.first().error = error.message ?: "保存失败"
                    if (SourceAccount.profile == null) onSaved()
                } finally {
                    save.isEnabled = true
                }
            }
        }
    }

    private fun showSourceLogin(onLogin: () -> Unit) {
        if (sourceLoginDialog?.isShowing == true) return
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
        }
        val name = EditText(this).apply {
            hint = "源站账号"
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
        }
        val password = EditText(this).apply {
            hint = "密码"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
        }
        val captcha = EditText(this).apply { hint = "验证码（若源站要求）"; isSingleLine = true }
        val density = resources.displayMetrics.density
        val captchaWidth = (108 * density).toInt()
        val captchaGap = (10 * density).toInt()
        val image = ImageView(this).apply {
            visibility = android.view.View.INVISIBLE
            contentDescription = "刷新验证码"
            isFocusable = true
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        listOf(name, password).forEach { input ->
            fields.addView(input, LinearLayout.LayoutParams(-1, -2).apply {
                marginEnd = captchaWidth + captchaGap
            })
        }
        val captchaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(captcha, LinearLayout.LayoutParams(0, -2, 1f))
            addView(image, LinearLayout.LayoutParams(captchaWidth, (44 * density).toInt()).apply {
                marginStart = captchaGap
            })
        }
        fields.addView(captchaRow, LinearLayout.LayoutParams(-1, -2))
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.user_center_login)
            .setView(fields)
            .setNegativeButton("取消", null)
            .setNeutralButton("刷新验证码", null)
            .setPositiveButton("登录", null)
            .create()
        sourceLoginDialog = dialog
        dialog.show()
        val submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val refresh = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        var captchaJob: kotlinx.coroutines.Job? = null
        var loginJob: kotlinx.coroutines.Job? = null
        val loadCaptcha = {
            captchaJob = lifecycleScope.launch {
                captcha.error = null
                submit.isEnabled = false
                refresh.isEnabled = false
                try {
                    val bitmap = SourceAccount.captcha() ?: error("源站未返回验证码图片")
                    if (dialog.isShowing) {
                        bitmap.density = android.graphics.Bitmap.DENSITY_NONE
                        image.setImageBitmap(bitmap)
                        image.visibility = android.view.View.VISIBLE
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (dialog.isShowing) captcha.error = "验证码加载失败，请重试"
                } finally {
                    submit.isEnabled = true
                    refresh.isEnabled = true
                }
            }
        }
        val scan = android.widget.Button(this).apply { text = "手机扫码输入" }
        val qr = ImageView(this).apply {
            visibility = android.view.View.GONE
            contentDescription = "手机扫码填写账号、密码和验证码"
        }
        fields.addView(scan)
        fields.addView(qr, LinearLayout.LayoutParams((144 * density).toInt(), (144 * density).toInt()).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        })
        scan.setOnClickListener {
            loginPush?.stop()
            loginPush = null
            val push = com.feixue.tv.search.QrPushServer(
                preferredPort = com.feixue.tv.settings.AppSettings.qrPushPort,
                onLogin = { account, secret, code ->
                    runOnUiThread {
                        if (dialog.isShowing && loginPush != null) {
                            name.setText(account)
                            password.setText(secret)
                            captcha.setText(code)
                            qr.visibility = android.view.View.GONE
                            loginPush?.stop()
                            loginPush = null
                            submit.requestFocus()
                        }
                    }
                },
                onKeyword = {},
            )
            if (push.start() && !push.accessUrl.startsWith("http://127.0.0.1:")) {
                loginPush = push
                qr.setImageBitmap(com.feixue.tv.search.QrCodeUtil.generate(push.accessUrl))
                qr.visibility = android.view.View.VISIBLE
            } else {
                push.stop()
                qr.visibility = android.view.View.GONE
                scan.error = "请确认电视和手机连接同一局域网"
            }
        }
        dialog.setOnDismissListener {
            sourceLoginDialog = null
            captchaJob?.cancel()
            loginJob?.cancel()
            loginPush?.stop()
            loginPush = null
        }
        refresh.setOnClickListener { loadCaptcha() }
        image.setOnClickListener { if (refresh.isEnabled) loadCaptcha() }
        submit.setOnClickListener {
            val username = name.text.toString().trim()
            if (username.isEmpty() || password.text.isEmpty()) {
                name.error = "请输入账号和密码"
                return@setOnClickListener
            }
            submit.isEnabled = false
            refresh.isEnabled = false
            name.error = null
            loginJob = lifecycleScope.launch {
                try {
                    SourceAccount.login(username, password.text.toString(), captcha.text.toString().trim())
                    if (dialog.isShowing) {
                        loginJob = null
                        dialog.dismiss()
                        onLogin()
                        if (intent.getBooleanExtra(EXTRA_FOCUS_LOGIN, false)) finish()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (dialog.isShowing) name.error = error.message ?: "源站登录失败"
                } finally {
                    submit.isEnabled = true
                    refresh.isEnabled = true
                }
            }
        }
        loadCaptcha()
    }

    internal companion object {
        private const val EXTRA_FOCUS_LOGIN = "focus_login"

        fun signInIntent(context: Context): Intent =
            Intent(context, UserCenterActivity::class.java).putExtra(EXTRA_FOCUS_LOGIN, true)
    }
}
