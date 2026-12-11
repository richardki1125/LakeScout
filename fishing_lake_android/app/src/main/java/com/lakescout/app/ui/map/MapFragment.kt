package com.lakescout.app.ui.map

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.SpannableString
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.textfield.TextInputEditText
import com.lakescout.app.BuildConfig
import com.lakescout.app.MainActivity
import com.lakescout.app.R
import com.lakescout.app.network.models.Lake
import com.lakescout.app.network.models.LakeCreateRequest
import com.lakescout.app.network.models.LakeDetail
import com.lakescout.app.network.models.LakeUpdateRequest
import com.lakescout.app.network.models.MapItem
import com.lakescout.app.utils.RemoteImageLoader
import com.lakescout.app.utils.SessionManager
import com.lakescout.app.utils.UserRole
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import java.text.NumberFormat
import java.util.Locale

class MapFragment : Fragment(R.layout.fragment_map) {

    private var mapView: MapView? = null
    private var mapManager: MapManager? = null
    private var mapListener: MapListener? = null
    private var lakeSearchInput: EditText? = null
    private var btnClearSearch: ImageButton? = null
    private var cardSearchResults: MaterialCardView? = null
    private var rvSearchResults: RecyclerView? = null
    private var pbSearchLoading: ProgressBar? = null
    private var tvSearchEmpty: TextView? = null
    private var fabAddLake: ExtendedFloatingActionButton? = null
    private var statusText: TextView? = null
    private var statusIcon: ImageView? = null
    private var loadingIndicator: ProgressBar? = null
    private var bottomSheetCard: MaterialCardView? = null
    private var cardLakePhoto: MaterialCardView? = null
    private var ivLakePhoto: ImageView? = null
    private var tvLakePhotoCaption: TextView? = null
    private var tvLakeCategoryBadge: TextView? = null
    private var photoLoadJob: Job? = null
    private var loadedPhotoUrl: String? = null
    private var tvLakeName: TextView? = null
    private var tvLakeMeta: TextView? = null
    private var tvLakePriceBadge: TextView? = null
    private var pbLakeDetail: ProgressBar? = null
    private var tvLakeDescription: TextView? = null
    private var tvLakeExtra: TextView? = null
    private var btnNavigate: MaterialButton? = null
    private var btnZoomLake: MaterialButton? = null
    private var rowLakeManageActions: View? = null
    private var btnEditLake: MaterialButton? = null
    private var btnDeleteLake: MaterialButton? = null
    private var tvAccountInitial: TextView? = null
    private var ivAccountIcon: ImageView? = null

    private lateinit var searchResultsAdapter: SearchResultsAdapter
    private lateinit var viewModel: MapViewModel
    private val sessionManager by lazy { SessionManager(requireContext()) }

    private var hasCenteredOnLocation = false
    private var suppressNextSearch = false

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            if (permissions.values.any { it }) {
                enableLocation()
            } else if (isAdded) {
                Toast.makeText(
                    requireContext(),
                    R.string.error_location_denied,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapManager.configure(requireContext().applicationContext)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[MapViewModel::class.java]

        val map = view.findViewById<MapView>(R.id.map)
        mapView = map

        statusText = view.findViewById(R.id.map_status_text)
        statusIcon = view.findViewById(R.id.map_status_icon)
        loadingIndicator = view.findViewById(R.id.map_loading_indicator)
        bottomSheetCard = view.findViewById(R.id.lake_bottom_sheet)
        cardLakePhoto = view.findViewById(R.id.card_lake_photo)
        ivLakePhoto = view.findViewById(R.id.iv_lake_photo)
        tvLakePhotoCaption = view.findViewById(R.id.tv_lake_photo_caption)
        tvLakeCategoryBadge = view.findViewById(R.id.tv_lake_category_badge)
        tvLakeName = view.findViewById(R.id.tv_lake_name)
        tvLakeMeta = view.findViewById(R.id.tv_lake_meta)
        tvLakePriceBadge = view.findViewById(R.id.tv_lake_price_badge)
        pbLakeDetail = view.findViewById(R.id.pb_lake_detail)
        tvLakeDescription = view.findViewById(R.id.tv_lake_description)
        tvLakeExtra = view.findViewById(R.id.tv_lake_extra)
        btnNavigate = view.findViewById(R.id.btn_navigate)
        btnZoomLake = view.findViewById(R.id.btn_zoom_lake)
        rowLakeManageActions = view.findViewById(R.id.row_lake_manage_actions)
        btnEditLake = view.findViewById(R.id.btn_edit_lake)
        btnDeleteLake = view.findViewById(R.id.btn_delete_lake)
        btnClearSearch = view.findViewById(R.id.btn_clear_search)
        cardSearchResults = view.findViewById(R.id.card_search_results)
        rvSearchResults = view.findViewById(R.id.rv_search_results)
        pbSearchLoading = view.findViewById(R.id.pb_search_loading)
        tvSearchEmpty = view.findViewById(R.id.tv_search_empty)
        fabAddLake = view.findViewById(R.id.fab_add_lake)
        tvAccountInitial = view.findViewById(R.id.tv_account_initial)
        ivAccountIcon = view.findViewById(R.id.iv_account_icon)

        view.findViewById<MaterialCardView>(R.id.btn_account).setOnClickListener {
            showProfileBottomSheet()
        }
        applyRoleBasedMapUi()

        fabAddLake?.setOnClickListener {
            openCreateLakeDialog()
        }

        view.findViewById<ImageButton>(R.id.btn_close_sheet).setOnClickListener {
            viewModel.clearSelection()
        }

        view.findViewById<FloatingActionButton>(R.id.fab_my_location).setOnClickListener {
            centerOnUserLocation()
        }

        view.findViewById<ImageButton>(R.id.btn_zoom_in).setOnClickListener {
            mapManager?.zoomIn()
        }

        view.findViewById<ImageButton>(R.id.btn_zoom_out).setOnClickListener {
            mapManager?.zoomOut()
        }

        val attribution = view.findViewById<TextView>(R.id.map_attribution)
        attribution.text = SpannableString(getString(R.string.map_attribution)).apply {
            setSpan(
                URLSpan("https://www.openstreetmap.org/copyright"),
                0,
                length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        attribution.movementMethod = LinkMovementMethod.getInstance()

        val searchInput = view.findViewById<EditText>(R.id.lake_search)
        lakeSearchInput = searchInput
        setupLakeSearch(searchInput)

        val manager = MapManager(
            context = requireContext(),
            mapView = map,
            onLakeClick = { item ->
                dismissSearchDropdown()
                viewModel.selectLake(item)
            },
            onClusterClick = { cluster ->
                dismissSearchDropdown()
                viewModel.clearSelection()
                mapManager?.zoomToCluster(cluster)
            },
            onEmptyMapTap = {
                dismissSearchDropdown()
                viewModel.clearSelection()
            }
        )
        mapManager = manager
        manager.initMap(
            centerLatitude = savedInstanceState?.getDouble(STATE_CENTER_LATITUDE),
            centerLongitude = savedInstanceState?.getDouble(STATE_CENTER_LONGITUDE),
            zoom = savedInstanceState?.getDouble(STATE_ZOOM)
        )
        hasCenteredOnLocation =
            savedInstanceState?.getBoolean(STATE_HAS_CENTERED_ON_LOCATION) ?: false

        observeViewModel()
        setupMapListener(map)
        map.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val sizeChanged =
                right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop
            if (sizeChanged && right > left && bottom > top) {
                requestVisibleMapItems()
            }
        }
        checkAndEnableLocation()

        if (sessionManager.getAccessToken() != null) {
            viewModel.refreshProfile()
        }
    }

    private fun currentRole(): UserRole =
        sessionManager.getCurrentSession()?.userRole ?: UserRole.GUEST

    private fun currentUserId(): Long? =
        sessionManager.getCurrentSession()?.takeIf { !it.isGuest }?.userId

    private fun applyRoleBasedMapUi() {
        val session = sessionManager.getCurrentSession()
        val role = session?.userRole ?: UserRole.GUEST

        val initial = session?.takeIf { !it.isGuest }?.username
            ?.trim()
            ?.firstOrNull()
            ?.uppercaseChar()

        if (initial != null) {
            tvAccountInitial?.text = initial.toString()
            tvAccountInitial?.visibility = View.VISIBLE
            ivAccountIcon?.visibility = View.GONE
        } else {
            tvAccountInitial?.visibility = View.GONE
            ivAccountIcon?.visibility = View.VISIBLE
        }

        fabAddLake?.visibility = if (role.canCreateLake()) View.VISIBLE else View.GONE
    }

    private fun showProfileBottomSheet() {
        val dialog = BottomSheetDialog(requireContext())
        val contentView = layoutInflater.inflate(R.layout.dialog_profile_sheet, null)
        dialog.setContentView(contentView)

        val session = sessionManager.getCurrentSession()
        val role = session?.userRole ?: UserRole.GUEST
        val isGuest = role == UserRole.GUEST

        val tvLetter = contentView.findViewById<TextView>(R.id.tv_profile_avatar_letter)
        val ivGuest = contentView.findViewById<ImageView>(R.id.iv_profile_avatar_guest)
        val tvName = contentView.findViewById<TextView>(R.id.tv_profile_name)
        val tvEmail = contentView.findViewById<TextView>(R.id.tv_profile_email)
        val tvRole = contentView.findViewById<TextView>(R.id.tv_profile_role_badge)
        val tvPermissions = contentView.findViewById<TextView>(R.id.tv_profile_permissions)
        val btnAdminUsers = contentView.findViewById<MaterialButton>(R.id.btn_profile_admin_users)
        val btnAction = contentView.findViewById<MaterialButton>(R.id.btn_profile_action)

        if (isGuest) {
            tvLetter.visibility = View.GONE
            ivGuest.visibility = View.VISIBLE
            tvName.text = getString(R.string.profile_guest_name)
            tvEmail.text = getString(R.string.profile_guest_subtitle)
            tvRole.text = getString(R.string.profile_role_guest)
            tvPermissions.text = getString(R.string.profile_perm_guest)
            btnAdminUsers.visibility = View.GONE
            btnAction.text = getString(R.string.profile_sign_in)
            btnAction.setBackgroundColor(
                ContextCompat.getColor(requireContext(), R.color.brand_primary)
            )
        } else {
            val initial =
                session?.username?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "U"
            tvLetter.text = initial
            tvLetter.visibility = View.VISIBLE
            ivGuest.visibility = View.GONE
            tvName.text = session?.username.orEmpty()
            tvEmail.text = session?.email.orEmpty()
            tvRole.text = when (role) {
                UserRole.ADMIN -> getString(R.string.profile_role_admin)
                UserRole.OWNER -> getString(R.string.profile_role_owner)
                else -> getString(R.string.profile_role_user)
            }
            tvPermissions.text = when (role) {
                UserRole.ADMIN -> getString(R.string.profile_perm_admin)
                UserRole.OWNER -> getString(R.string.profile_perm_owner)
                else -> getString(R.string.profile_perm_user)
            }
            btnAdminUsers.visibility = if (role.canManageUsers()) View.VISIBLE else View.GONE
            btnAdminUsers.setOnClickListener {
                dialog.dismiss()
                (activity as? MainActivity)?.openAdminUsers()
            }
            btnAction.text = getString(R.string.profile_logout)
            btnAction.setBackgroundColor(
                ContextCompat.getColor(requireContext(), R.color.brand_accent)
            )
        }

        btnAction.setOnClickListener {
            dialog.dismiss()
            sessionManager.clearSession()
            (activity as? MainActivity)?.openLogin()
        }

        dialog.show()
    }

    private fun openCreateLakeDialog() {
        val center = mapView?.mapCenter ?: GeoPoint(
            MapManager.DEFAULT_ROMANIA_LAT,
            MapManager.DEFAULT_ROMANIA_LON
        )
        showLakeEditorDialog(
            title = getString(R.string.lake_editor_create_title),
            coordsLabel = getString(
                R.string.lake_editor_coords_hint,
                center.latitude,
                center.longitude
            ),
            initialName = "",
            initialCounty = "",
            initialSettlement = "",
            initialPrice = null,
            initialPhone = "",
            initialFish = "",
            initialPhotoUrl = "",
            initialDescription = ""
        ) { name, county, settlement, price, phone, fish, photoUrl, description ->
            viewModel.createLake(
                request = LakeCreateRequest(
                    name = name,
                    lat = center.latitude,
                    lon = center.longitude,
                    county = county,
                    nearestSettlement = settlement,
                    pricePerDay = price,
                    contactPhone = phone,
                    fishTypes = fish,
                    description = description
                ),
                photoUrl = photoUrl
            )
        }
    }

    private fun openEditLakeDialog(selected: SelectedLakeState) {
        val item = selected.item
        val detail = selected.detail
        val lakeId = detail?.lakeId ?: item.lakeId ?: return
        val lat = detail?.lat ?: item.lat
        val lon = detail?.lon ?: item.lon

        showLakeEditorDialog(
            title = getString(R.string.lake_editor_edit_title),
            coordsLabel = getString(R.string.sheet_coordinates, lat, lon),
            initialName = detail?.name ?: item.name.orEmpty(),
            initialCounty = detail?.county ?: item.county.orEmpty(),
            initialSettlement = detail?.nearestSettlement.orEmpty(),
            initialPrice = detail?.pricePerDay ?: item.pricePerDay,
            initialPhone = detail?.contactPhone.orEmpty(),
            initialFish = detail?.fishTypes.orEmpty(),
            initialPhotoUrl = "",
            initialDescription = detail?.description.orEmpty()
        ) { name, county, settlement, price, phone, fish, photoUrl, description ->
            viewModel.updateLake(
                lakeId = lakeId,
                request = LakeUpdateRequest(
                    name = name,
                    county = county,
                    nearestSettlement = settlement,
                    pricePerDay = price,
                    contactPhone = phone,
                    fishTypes = fish,
                    description = description
                ),
                photoUrl = photoUrl
            )
        }
    }

    private fun showLakeEditorDialog(
        title: String,
        coordsLabel: String,
        initialName: String,
        initialCounty: String,
        initialSettlement: String,
        initialPrice: Double?,
        initialPhone: String,
        initialFish: String,
        initialPhotoUrl: String,
        initialDescription: String,
        onSubmit: (
            name: String,
            county: String?,
            settlement: String?,
            price: Double?,
            phone: String?,
            fish: String?,
            photoUrl: String?,
            description: String?
        ) -> Unit
    ) {
        val dialog = BottomSheetDialog(requireContext())
        val sheetView = layoutInflater.inflate(R.layout.dialog_lake_editor, null)
        dialog.setContentView(sheetView)

        sheetView.findViewById<TextView>(R.id.tv_editor_title).text = title
        sheetView.findViewById<TextView>(R.id.tv_editor_coords).text = coordsLabel

        val etName = sheetView.findViewById<TextInputEditText>(R.id.et_lake_name)
        val etCounty = sheetView.findViewById<TextInputEditText>(R.id.et_lake_county)
        val etSettlement = sheetView.findViewById<TextInputEditText>(R.id.et_lake_settlement)
        val etPrice = sheetView.findViewById<TextInputEditText>(R.id.et_lake_price)
        val etPhone = sheetView.findViewById<TextInputEditText>(R.id.et_lake_phone)
        val etFish = sheetView.findViewById<TextInputEditText>(R.id.et_lake_fish)
        val etPhotoUrl = sheetView.findViewById<TextInputEditText>(R.id.et_lake_photo_url)
        val etDescription = sheetView.findViewById<TextInputEditText>(R.id.et_lake_description)
        val btnSave = sheetView.findViewById<MaterialButton>(R.id.btn_save_lake)

        etName.setText(initialName)
        etCounty.setText(initialCounty)
        etSettlement.setText(initialSettlement)
        if (initialPrice != null) {
            etPrice.setText(
                if (initialPrice % 1.0 == 0.0) initialPrice.toInt().toString()
                else initialPrice.toString()
            )
        }
        etPhone.setText(initialPhone)
        etFish.setText(initialFish)
        etPhotoUrl.setText(initialPhotoUrl)
        etDescription.setText(initialDescription)

        btnSave.setOnClickListener {
            val name = etName.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                Toast.makeText(
                    requireContext(),
                    R.string.lake_error_name_required,
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            val priceText = etPrice.text?.toString()?.trim().orEmpty()
            val price = priceText.replace(',', '.').toDoubleOrNull()

            onSubmit(
                name,
                etCounty.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                etSettlement.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                price,
                etPhone.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                etFish.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                etPhotoUrl.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                etDescription.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            )
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun confirmDeleteLake(lakeId: Long, lakeName: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.lake_delete_confirm_title)
            .setMessage(getString(R.string.lake_delete_confirm_message, lakeName))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                viewModel.deleteLake(lakeId)
            }
            .show()
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.mapState.collect { state ->
                        mapManager?.displayMapItems(state.items, state.zoom)
                        renderStatusPill(state)
                    }
                }
                launch {
                    viewModel.selectedLake.collect { selected ->
                        mapManager?.setSelectedLakeId(selected?.item?.id)
                        renderBottomSheet(selected)
                    }
                }
                launch {
                    viewModel.searchState.collect { search ->
                        renderSearchDropdown(search)
                    }
                }
                launch {
                    viewModel.actions.collect { action ->
                        val context = context ?: return@collect
                        when (action) {
                            is MapActionEvent.LakeCreated -> {
                                Toast.makeText(context, action.message, Toast.LENGTH_SHORT).show()
                                mapManager?.centerOnLocation(
                                    GeoPoint(action.item.lat, action.item.lon),
                                    15.5
                                )
                                requestVisibleMapItems()
                            }

                            is MapActionEvent.LakeUpdated -> {
                                Toast.makeText(context, action.message, Toast.LENGTH_SHORT).show()
                                requestVisibleMapItems()
                            }

                            is MapActionEvent.LakeDeleted -> {
                                Toast.makeText(context, action.message, Toast.LENGTH_SHORT).show()
                                requestVisibleMapItems()
                            }

                            is MapActionEvent.ProfileRefreshed -> {
                                sessionManager.updateCurrentUserMetadata(
                                    username = action.profile.username,
                                    email = action.profile.email,
                                    role = action.profile.role
                                )
                                applyRoleBasedMapUi()
                                renderBottomSheet(viewModel.selectedLake.value)
                            }
                        }
                    }
                }
                launch {
                    viewModel.errors.collect { event ->
                        val context = context ?: return@collect
                        when (event) {
                            is MapErrorEvent.SearchFailed -> Toast.makeText(
                                context,
                                getString(R.string.error_search_failed, event.detail),
                                Toast.LENGTH_SHORT
                            ).show()

                            is MapErrorEvent.SearchUnreachable -> Toast.makeText(
                                context,
                                getString(R.string.error_search_unreachable, event.detail),
                                Toast.LENGTH_SHORT
                            ).show()

                            is MapErrorEvent.LakesLoadFailed -> Toast.makeText(
                                context,
                                getString(R.string.error_lakes_load_failed, event.detail),
                                Toast.LENGTH_LONG
                            ).show()

                            is MapErrorEvent.BackendUnreachable -> Toast.makeText(
                                context,
                                getString(
                                    R.string.error_backend_unreachable,
                                    BuildConfig.BACKEND_BASE_URL,
                                    event.detail
                                ),
                                Toast.LENGTH_LONG
                            ).show()

                            is MapErrorEvent.ActionFailed -> Toast.makeText(
                                context,
                                event.detail,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }
    }

    private fun renderStatusPill(state: MapUiState) {
        loadingIndicator?.visibility = if (state.isLoading) View.VISIBLE else View.GONE
        statusIcon?.visibility = if (state.isLoading) View.GONE else View.VISIBLE
        val formattedCount = NumberFormat.getIntegerInstance(Locale("hu", "HU"))
            .format(state.totalCount)

        statusText?.text = when {
            state.isLoading && state.totalCount == 0 -> getString(R.string.map_status_loading)
            state.totalCount == 0 -> getString(R.string.map_status_empty)
            state.zoom < MapManager.ZOOM_MINI_DOT_MAX ->
                getString(R.string.map_status_zoom_hint, formattedCount)

            else -> getString(R.string.map_status_count, formattedCount)
        }
    }

    private fun renderBottomSheet(selected: SelectedLakeState?) {
        val card = bottomSheetCard ?: return
        if (selected == null) {
            photoLoadJob?.cancel()
            loadedPhotoUrl = null
            cardLakePhoto?.visibility = View.GONE
            if (card.visibility == View.VISIBLE) {
                card.animate()
                    .translationY(card.height.toFloat().coerceAtLeast(240f))
                    .alpha(0f)
                    .setDuration(180L)
                    .withEndAction {
                        card.visibility = View.GONE
                        card.translationY = 0f
                        card.alpha = 1f
                    }
                    .start()
            }
            return
        }

        val item = selected.item
        val detail = selected.detail
        val ownerId = detail?.ownerId ?: item.ownerId
        val role = currentRole()
        val userId = currentUserId()
        val isOwnLake = userId != null && ownerId != null && ownerId == userId

        renderLakePhoto(detail)

        tvLakeCategoryBadge?.setText(
            if (isOwnLake) R.string.sheet_badge_owned else R.string.sheet_badge_water
        )
        tvLakeName?.text = detail?.name ?: item.name.orEmpty()
        tvLakeMeta?.text = buildMetaSummary(item, detail)
        pbLakeDetail?.visibility = if (selected.isLoadingDetail) View.VISIBLE else View.GONE

        val price = detail?.pricePerDay ?: item.pricePerDay
        if (price != null) {
            val formattedPrice = if (price % 1.0 == 0.0) {
                price.toInt().toString()
            } else {
                String.format(Locale.US, "%.2f", price)
            }
            tvLakePriceBadge?.text = getString(R.string.sheet_price_per_day, formattedPrice)
            tvLakePriceBadge?.visibility = View.VISIBLE
        } else {
            tvLakePriceBadge?.visibility = View.GONE
        }

        val description = detail?.description?.takeIf { it.isNotBlank() }
        tvLakeDescription?.text = description ?: getString(R.string.sheet_default_description)

        val extraParts = buildList {
            detail?.fishTypes?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.sheet_fish_types, it))
            }
            detail?.contactPhone?.takeIf { it.isNotBlank() }?.let {
                add(getString(R.string.sheet_contact_phone, it))
            }
        }
        if (extraParts.isNotEmpty()) {
            tvLakeExtra?.text = extraParts.joinToString("\n")
            tvLakeExtra?.visibility = View.VISIBLE
        } else {
            tvLakeExtra?.visibility = View.GONE
        }

        btnNavigate?.setOnClickListener {
            openExternalNavigation(
                lat = detail?.lat ?: item.lat,
                lon = detail?.lon ?: item.lon,
                name = detail?.name ?: item.name.orEmpty()
            )
        }
        btnZoomLake?.setOnClickListener {
            mapManager?.centerOnLocation(
                GeoPoint(detail?.lat ?: item.lat, detail?.lon ?: item.lon),
                16.0
            )
        }

        val lakeId = detail?.lakeId ?: item.lakeId
        val canManage = lakeId != null && role.canEditLake(ownerId, userId)
        rowLakeManageActions?.visibility = if (canManage) View.VISIBLE else View.GONE
        if (canManage) {
            val manageableLakeId = lakeId ?: return
            btnEditLake?.setOnClickListener { openEditLakeDialog(selected) }
            btnDeleteLake?.setOnClickListener {
                confirmDeleteLake(manageableLakeId, detail?.name ?: item.name.orEmpty())
            }
        }

        if (card.visibility != View.VISIBLE) {
            card.visibility = View.VISIBLE
            card.alpha = 0f
            card.translationY = 180f
            card.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(220L)
                .start()
        }
    }

    private fun renderLakePhoto(detail: LakeDetail?) {
        val photoCard = cardLakePhoto ?: return
        val imageView = ivLakePhoto ?: return
        val captionView = tvLakePhotoCaption

        val firstPhoto = detail?.photos?.firstOrNull()
        val photoUrl = detail?.primaryPhotoUrl ?: firstPhoto?.photoUrl
        if (photoUrl.isNullOrBlank()) {
            photoLoadJob?.cancel()
            loadedPhotoUrl = null
            photoCard.visibility = View.GONE
            imageView.setImageDrawable(null)
            return
        }

        if (loadedPhotoUrl == photoUrl && photoCard.visibility == View.VISIBLE) {
            return
        }

        loadedPhotoUrl = photoUrl
        photoLoadJob?.cancel()
        photoLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val bitmap = RemoteImageLoader.loadBitmap(photoUrl)
            if (loadedPhotoUrl != photoUrl || !isAdded) return@launch
            if (bitmap != null) {
                imageView.setImageBitmap(bitmap)
                val caption = firstPhoto?.caption?.takeIf { it.isNotBlank() }
                if (caption != null) {
                    captionView?.text = caption
                    captionView?.visibility = View.VISIBLE
                } else {
                    captionView?.visibility = View.GONE
                }
                photoCard.alpha = 0f
                photoCard.visibility = View.VISIBLE
                photoCard.animate().alpha(1f).setDuration(220L).start()
            } else {
                photoCard.visibility = View.GONE
            }
        }
    }

    private fun buildMetaSummary(item: MapItem, detail: LakeDetail?): String {
        val parts = mutableListOf<String>()

        mapManager?.currentUserLocation()?.let { userLoc ->
            val distanceMeters = FloatArray(1)
            Location.distanceBetween(
                userLoc.latitude,
                userLoc.longitude,
                detail?.lat ?: item.lat,
                detail?.lon ?: item.lon,
                distanceMeters
            )
            val meters = distanceMeters[0]
            if (meters < 1000f) {
                parts.add(getString(R.string.sheet_distance_m, meters.toInt()))
            } else {
                parts.add(getString(R.string.sheet_distance_km, meters / 1000.0))
            }
        }

        val settlement = detail?.nearestSettlement?.takeIf { it.isNotBlank() }
        val county = (detail?.county ?: item.county)?.takeIf { it.isNotBlank() }
        listOfNotNull(settlement, county).joinToString(", ").takeIf { it.isNotEmpty() }?.let {
            parts.add(it)
        }

        if (parts.isEmpty()) {
            parts.add(
                getString(
                    R.string.sheet_coordinates,
                    detail?.lat ?: item.lat,
                    detail?.lon ?: item.lon
                )
            )
        }
        return parts.joinToString(" • ")
    }

    private fun openExternalNavigation(lat: Double, lon: Double, name: String) {
        val label = Uri.encode(name)
        val geoUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
        val mapIntent = Intent(Intent.ACTION_VIEW, geoUri)
        try {
            startActivity(mapIntent)
        } catch (_: ActivityNotFoundException) {
            val webUri = Uri.parse(
                "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=15/$lat/$lon"
            )
            startActivity(Intent(Intent.ACTION_VIEW, webUri))
        }
    }

    private fun centerOnUserLocation() {
        val currentLocation = mapManager?.currentUserLocation()
        if (currentLocation != null) {
            mapManager?.centerOnLocation(currentLocation, 15.5)
            requestVisibleMapItems()
            return
        }

        val context = requireContext()
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            checkAndEnableLocation()
        } else {
            Toast.makeText(context, R.string.error_location_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupLakeSearch(searchInput: EditText) {
        searchResultsAdapter = SearchResultsAdapter(
            subtitleProvider = { lake -> buildSearchSubtitle(lake) },
            onLakeSelected = { lake -> onSearchResultClicked(lake) }
        )
        rvSearchResults?.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = searchResultsAdapter
        }

        btnClearSearch?.setOnClickListener {
            suppressNextSearch = true
            searchInput.text.clear()
            suppressNextSearch = false
            viewModel.clearSearchResults()
            cardSearchResults?.visibility = View.GONE
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) =
                Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                btnClearSearch?.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (suppressNextSearch) {
                    return
                }
                viewModel.searchLakes(s?.toString().orEmpty())
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val topResult = viewModel.searchState.value.results.firstOrNull()
                if (topResult != null) {
                    onSearchResultClicked(topResult)
                } else {
                    hideKeyboard(searchInput)
                }
                true
            } else {
                false
            }
        }
    }

    private fun renderSearchDropdown(state: SearchUiState) {
        val card = cardSearchResults ?: return
        val rv = rvSearchResults ?: return
        val pb = pbSearchLoading
        val empty = tvSearchEmpty

        val shouldShow = state.query.length >= MapViewModel.MIN_SEARCH_LENGTH &&
            (state.isSearching || state.results.isNotEmpty() || state.hasSearched)

        if (!shouldShow) {
            card.visibility = View.GONE
            searchResultsAdapter.submitList(emptyList())
            return
        }

        card.visibility = View.VISIBLE
        pb?.visibility = if (state.isSearching) View.VISIBLE else View.GONE
        searchResultsAdapter.submitList(state.results)

        if (state.results.isNotEmpty()) {
            rv.visibility = View.VISIBLE
            empty?.visibility = View.GONE
        } else if (!state.isSearching && state.hasSearched) {
            rv.visibility = View.GONE
            empty?.visibility = View.VISIBLE
        } else {
            rv.visibility = View.GONE
            empty?.visibility = View.GONE
        }
    }

    private fun onSearchResultClicked(lake: Lake) {
        val input = lakeSearchInput
        suppressNextSearch = true
        input?.setText(lake.name)
        input?.setSelection(lake.name.length)
        suppressNextSearch = false
        input?.clearFocus()
        input?.let(::hideKeyboard)

        viewModel.clearSearchResults()
        cardSearchResults?.visibility = View.GONE

        // Jump pixel-exact to the lake's coordinates, render its selected pin immediately,
        // then load surrounding pins once the MapView boundingBox reflects the new center.
        val target = GeoPoint(lake.lat, lake.lon)
        mapManager?.focusOnExactLocation(target, MapViewModel.SEARCH_FOCUS_ZOOM)
        viewModel.selectSearchedLake(lake)
        mapView?.post {
            requestVisibleMapItems()
        }
    }

    private fun dismissSearchDropdown() {
        val input = lakeSearchInput
        if (input != null && input.hasFocus()) {
            input.clearFocus()
            hideKeyboard(input)
        }
        cardSearchResults?.visibility = View.GONE
    }

    private fun buildSearchSubtitle(lake: Lake): String {
        val parts = mutableListOf<String>()
        listOfNotNull(
            lake.nearestSettlement?.takeIf { it.isNotBlank() },
            lake.county?.takeIf { it.isNotBlank() }
        ).joinToString(", ").takeIf { it.isNotEmpty() }?.let(parts::add)

        mapManager?.currentUserLocation()?.let { userLoc ->
            val distanceMeters = FloatArray(1)
            Location.distanceBetween(
                userLoc.latitude,
                userLoc.longitude,
                lake.lat,
                lake.lon,
                distanceMeters
            )
            val meters = distanceMeters[0]
            if (meters < 1000f) {
                parts.add(getString(R.string.sheet_distance_m, meters.toInt()))
            } else {
                parts.add(getString(R.string.sheet_distance_km, meters / 1000.0))
            }
        }

        if (parts.isEmpty()) {
            parts.add(getString(R.string.sheet_coordinates, lake.lat, lake.lon))
        }
        return parts.joinToString(" • ")
    }

    private class SearchResultsAdapter(
        private val subtitleProvider: (Lake) -> String,
        private val onLakeSelected: (Lake) -> Unit
    ) : RecyclerView.Adapter<SearchResultsAdapter.ResultViewHolder>() {

        private var items: List<Lake> = emptyList()

        fun submitList(newItems: List<Lake>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ResultViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_search_result, parent, false)
            return ResultViewHolder(view)
        }

        override fun onBindViewHolder(holder: ResultViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        inner class ResultViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val tvName: TextView = itemView.findViewById(R.id.tv_search_lake_name)
            private val tvSubtitle: TextView = itemView.findViewById(R.id.tv_search_lake_subtitle)

            fun bind(lake: Lake) {
                tvName.text = lake.name
                tvSubtitle.text = subtitleProvider(lake)
                itemView.setOnClickListener { onLakeSelected(lake) }
            }
        }
    }

    private fun hideKeyboard(view: View) {
        val imm =
            requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun setupMapListener(map: MapView) {
        val listener = object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                requestVisibleMapItems()
                return true
            }

            override fun onZoom(event: ZoomEvent?): Boolean {
                requestVisibleMapItems()
                return true
            }
        }
        mapListener = listener
        map.addMapListener(listener)
    }

    private fun requestVisibleMapItems() {
        val manager = mapManager ?: return
        val bounds = manager.boundingBox()
        viewModel.scheduleMapLoad(
            zoomLevel = manager.zoomLevel(),
            minLatitude = bounds.latSouth,
            minLongitude = bounds.lonWest,
            maxLatitude = bounds.latNorth,
            maxLongitude = bounds.lonEast
        )
    }

    private fun checkAndEnableLocation() {
        val context = requireContext()
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            enableLocation()
        }
    }

    private fun enableLocation() {
        mapManager?.setupLocationOverlay { location ->
            activity?.runOnUiThread {
                if (!hasCenteredOnLocation && isAdded) {
                    hasCenteredOnLocation = true
                    mapManager?.centerOnLocation(location, 15.0)
                    requestVisibleMapItems()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        mapManager?.onResume()
        applyRoleBasedMapUi()
    }

    override fun onPause() {
        super.onPause()
        mapManager?.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val map = mapView
        val manager = mapManager
        if (map != null && manager != null) {
            val center = map.mapCenter
            outState.putDouble(STATE_CENTER_LATITUDE, center.latitude)
            outState.putDouble(STATE_CENTER_LONGITUDE, center.longitude)
            outState.putDouble(STATE_ZOOM, manager.zoomLevel())
            outState.putBoolean(STATE_HAS_CENTERED_ON_LOCATION, hasCenteredOnLocation)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        mapListener?.let { mapView?.removeMapListener(it) }
        mapListener = null
        mapManager?.onDestroy()
        mapManager = null
        mapView = null
        lakeSearchInput = null
        btnClearSearch = null
        cardSearchResults = null
        rvSearchResults = null
        pbSearchLoading = null
        tvSearchEmpty = null
        fabAddLake = null
        statusText = null
        statusIcon = null
        loadingIndicator = null
        bottomSheetCard = null
        cardLakePhoto = null
        ivLakePhoto = null
        tvLakePhotoCaption = null
        photoLoadJob?.cancel()
        photoLoadJob = null
        loadedPhotoUrl = null
        tvLakeCategoryBadge = null
        tvLakeName = null
        tvLakeMeta = null
        tvLakePriceBadge = null
        pbLakeDetail = null
        tvLakeDescription = null
        tvLakeExtra = null
        btnNavigate = null
        btnZoomLake = null
        rowLakeManageActions = null
        btnEditLake = null
        btnDeleteLake = null
        tvAccountInitial = null
        ivAccountIcon = null
        super.onDestroyView()
    }

    private companion object {
        const val STATE_CENTER_LATITUDE = "map_center_latitude"
        const val STATE_CENTER_LONGITUDE = "map_center_longitude"
        const val STATE_ZOOM = "map_zoom"
        const val STATE_HAS_CENTERED_ON_LOCATION = "has_centered_on_location"
    }
}
