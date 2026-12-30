package com.shopkeeper.mobileshop.ui.auth

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.shopkeeper.mobileshop.R
import com.shopkeeper.mobileshop.utils.AppMode

class AccessControlActivity : AppCompatActivity() {

    private lateinit var rvUsers: RecyclerView
    private lateinit var adapter: UserAdapter
    private val usersList = mutableListOf<Map<String, Any>>()
    private var db: FirebaseFirestore? = null
    private var usersListener: ListenerRegistration? = null
    private var currentAdminUid: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_access_control)

        rvUsers = findViewById(R.id.rvUsers)
        rvUsers.layoutManager = LinearLayoutManager(this)
        adapter = UserAdapter(usersList)
        rvUsers.adapter = adapter

        val currentUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
        val firestore = runCatching { FirebaseFirestore.getInstance() }.getOrNull()
        if (currentUser == null || firestore == null) {
            Toast.makeText(this, "Unauthorized: Please sign in as App Owner.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        currentAdminUid = currentUser.uid
        db = firestore

        if (!currentUser.email.isNullOrBlank() && !currentUser.isEmailVerified) {
            Toast.makeText(this, "Please verify your email address before accessing Admin Controls.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        // Verify caller is actually an authorized App Owner/Admin before attaching user list listener
        firestore.collection("users").document(currentUser.uid).get()
            .addOnSuccessListener { doc ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener
                val role = doc.getString("role").orEmpty()
                val isApproved = doc.getBoolean("approved") == true
                val isAppOwnerFlag = doc.getBoolean("isAppOwner") == true
                if (!isApproved || (!isAppOwnerFlag && role != "OWNER" && role != "APP_ADMIN")) {
                    Toast.makeText(this, "Access denied: Approved App Owner privileges required.", Toast.LENGTH_LONG).show()
                    finish()
                    return@addOnSuccessListener
                }
                attachUsersListener(firestore)
            }
            .addOnFailureListener { e ->
                if (isFinishing || isDestroyed) return@addOnFailureListener
                Toast.makeText(this, "Authorization check failed: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                finish()
            }
    }

    private fun attachUsersListener(firestore: FirebaseFirestore) {
        usersListener?.remove()
        usersListener = firestore.collection("users").addSnapshotListener { snapshot, e ->
            if (isFinishing || isDestroyed) return@addSnapshotListener
            if (e != null) {
                Toast.makeText(this, "Listen failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                return@addSnapshotListener
            }

            if (snapshot != null) {
                usersList.clear()
                for (doc in snapshot.documents) {
                    val data = doc.data?.toMutableMap() ?: continue
                    data["uid"] = doc.id
                    usersList.add(data)
                }
                adapter.notifyDataSetChanged()
            }
        }
    }

    override fun onDestroy() {
        usersListener?.remove()
        usersListener = null
        super.onDestroy()
    }

    inner class UserAdapter(private val users: List<Map<String, Any>>) :
        RecyclerView.Adapter<UserAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvEmail: TextView = view.findViewById(R.id.tvEmail)
            val tvRole: TextView = view.findViewById(R.id.tvRole)
            val tvStatus: TextView = view.findViewById(R.id.tvStatus)
            val btnAction: Button = view.findViewById(R.id.btnAction)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_user_access, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val user = users[position]
            val email = user["email"] as? String ?: ""
            val role = user["role"] as? String ?: AppMode.BASIC_USER.name
            val requestedRole = user["requestedRole"] as? String ?: ""
            val shopCode = user["shopCode"] as? String ?: ""
            val approved = user["approved"] as? Boolean ?: false
            val uid = user["uid"] as? String ?: ""

            holder.tvEmail.text = email
            holder.tvRole.text = buildString {
                append("Role: $role")
                if (requestedRole.isNotBlank() && requestedRole != role) {
                    append(" (Requested: $requestedRole)")
                }
                if (shopCode.isNotBlank()) {
                    append(" • Shop: $shopCode")
                }
            }
            holder.tvStatus.text = if (approved) "Approved" else "Pending"

            holder.btnAction.text = "Manage"
            holder.btnAction.setOnClickListener {
                showManageDialog(uid, role)
            }
        }

        override fun getItemCount() = users.size
    }

    private fun showManageDialog(uid: String, currentRole: String) {
        val firestore = db ?: return
        val roles = arrayOf(
            AppMode.OWNER.name,
            AppMode.SHOP_OWNER.name,
            AppMode.SELLER_STAFF.name,
            AppMode.REPAIR_TECH.name,
            AppMode.BASIC_USER.name
        )
        val checkedItem = roles.indexOf(currentRole).takeIf { it >= 0 } ?: (roles.size - 1)
        var selectedRole = roles[checkedItem]

        MaterialAlertDialogBuilder(this)
            .setTitle("Manage User Access")
            .setSingleChoiceItems(roles, checkedItem) { _, which ->
                selectedRole = roles[which]
            }
            .setPositiveButton("Approve/Update") { _, _ ->
                firestore.collection("users").document(uid).update(
                    mapOf(
                        "role" to selectedRole,
                        "approved" to (selectedRole != AppMode.BASIC_USER.name),
                        "approvedBy" to currentAdminUid,
                        "updatedAt" to System.currentTimeMillis()
                    )
                ).addOnSuccessListener {
                    Toast.makeText(this, "User updated to $selectedRole.", Toast.LENGTH_SHORT).show()
                }.addOnFailureListener { e ->
                    Toast.makeText(this, "Update failed: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Revoke/Kick") { _, _ ->
                if (uid == currentAdminUid) {
                    Toast.makeText(this, "You cannot revoke your own admin account.", Toast.LENGTH_LONG).show()
                    return@setNegativeButton
                }
                firestore.collection("users").document(uid).update(
                    mapOf(
                        "approved" to false,
                        "role" to AppMode.BASIC_USER.name,
                        "approvedBy" to currentAdminUid,
                        "updatedAt" to System.currentTimeMillis()
                    )
                ).addOnSuccessListener {
                    Toast.makeText(this, "User access revoked.", Toast.LENGTH_SHORT).show()
                }.addOnFailureListener { e ->
                    Toast.makeText(this, "Revoke failed: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Cancel", null)
            .show()
    }
}
