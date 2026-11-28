
package com.nemo.ai

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

class PhotoPickerActivity : Activity() {

    companion object {
        private const val REQUEST_PICK_IMAGE = 4101
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            val pickerIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }

            startActivityForResult(pickerIntent, REQUEST_PICK_IMAGE)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Nemo couldn't open the photo picker.",
                Toast.LENGTH_SHORT
            ).show()
            finish()
        }
    }

    @Deprecated("Uses the Activity result callback")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode != REQUEST_PICK_IMAGE) {
            finish()
            return
        }

        if (resultCode == RESULT_OK) {
            val uri = data?.data

            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                    // The picker may provide a temporary read grant instead.
                }

                val serviceIntent = Intent(
                    this,
                    OverlayService::class.java
                ).apply {
                    action = "PHOTO"
                    putExtra("uri", uri.toString())
                }

                try {
                    startService(serviceIntent)
                } catch (_: Exception) {
                    Toast.makeText(
                        this,
                        "Couldn't send the photo to Nemo. Open Nemo and try again.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        finish()
    }
}
