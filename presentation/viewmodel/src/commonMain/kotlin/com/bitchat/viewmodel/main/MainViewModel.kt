package com.bitchat.viewmodel.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bitchat.domain.app.ClearAllData
import com.bitchat.domain.app.ObserveAppTheme
import com.bitchat.domain.app.model.ActiveState
import com.bitchat.domain.app.model.AppTheme
import com.bitchat.domain.app.model.UserState
import com.bitchat.domain.base.invoke
import com.bitchat.domain.chat.ObserveJoinedChannels
import com.bitchat.domain.chat.LeaveChannel
import com.bitchat.domain.chat.ClearSelectedPrivatePeer
import com.bitchat.domain.chat.ResolveChatFallback
import com.bitchat.domain.chat.MarkPrivateChatRead
import com.bitchat.domain.chat.ObserveMeshChannelPeople
import com.bitchat.domain.chat.ObserveLatestUnreadPrivatePeer
import com.bitchat.domain.chat.ObservePeerSessionStates
import com.bitchat.domain.chat.ObservePrivateChats
import com.bitchat.domain.chat.ObserveUnreadPrivatePeers
import com.bitchat.domain.location.AskForLocationAccess
import com.bitchat.domain.location.ObserveChannelParticipants
import com.bitchat.domain.location.ObserveCurrentChannelBookmarkState
import com.bitchat.domain.location.ObserveHasNotes
import com.bitchat.domain.location.ObserveLocationServicesEnabled
import com.bitchat.domain.location.ObservePermissionState
import com.bitchat.domain.location.ToggleBookmark
import com.bitchat.domain.location.model.GeoPerson
import com.bitchat.domain.nostr.ObservePowSettings
import com.bitchat.domain.tor.ObserveTorStatus
import com.bitchat.domain.tor.model.TorMode
import com.bitchat.domain.user.ObserveUserNickname
import com.bitchat.domain.user.GetUserState
import com.bitchat.domain.user.ObserveFavorites
import com.bitchat.domain.user.ObserveUserState
import com.bitchat.domain.user.SaveUserStateAction
import com.bitchat.domain.user.SetUserNickname
import com.bitchat.domain.user.ToggleFavorite
import com.bitchat.domain.user.model.FavoriteRelationship
import com.bitchat.domain.user.model.UserStateAction
import com.bitchat.viewmodel.navigation.Back
import com.bitchat.viewmodel.navigation.BluetoothDisabled
import com.bitchat.viewmodel.navigation.Chat
import com.bitchat.viewmodel.navigation.LocationNotes
import com.bitchat.viewmodel.navigation.LocationServicesDisabled
import com.bitchat.viewmodel.navigation.Locations
import com.bitchat.viewmodel.navigation.MainNavigation
import com.bitchat.viewmodel.navigation.OptimizationsSuggested
import com.bitchat.viewmodel.navigation.PermissionsRequest
import com.bitchat.viewmodel.navigation.Settings
import com.bitchat.viewmodel.navigation.toNavigationString
import com.bitchat.viewvo.chat.HeaderState
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlin.time.Clock
import com.bitchat.domain.location.model.Channel as BitchatChannel

class MainViewModel(
    private val getUserState: GetUserState,
    private val observeUserState: ObserveUserState,
    private val observeAppTheme: ObserveAppTheme,
    private val observePowSettings: ObservePowSettings,
    private val observeTorStatus: ObserveTorStatus,
    private val observeJoinedChannels: ObserveJoinedChannels,
    private val observeUserNickname: ObserveUserNickname,
    private val observePrivateChats: ObservePrivateChats,
    private val observeUnreadPrivatePeers: ObserveUnreadPrivatePeers,
    private val observeLatestUnreadPrivatePeer: ObserveLatestUnreadPrivatePeer,
    private val observePeerSessionStates: ObservePeerSessionStates,
    private val observeLocationServicesEnabled: ObserveLocationServicesEnabled,
    private val observePermissionState: ObservePermissionState,
    private val observeCurrentChannelBookmarkState: ObserveCurrentChannelBookmarkState,
    private val observeHasNotes: ObserveHasNotes,
    private val observeChannelParticipants: ObserveChannelParticipants,
    private val observeFavorites: ObserveFavorites,
    private val toggleFavoriteUseCase: ToggleFavorite,
    private val leaveChannel: LeaveChannel,
    private val setUserNickname: SetUserNickname,
    private val toggleBookmarkUseCase: ToggleBookmark,
    private val saveUserStateAction: SaveUserStateAction,
    private val markPrivateChatRead: MarkPrivateChatRead,
    private val clearAllData: ClearAllData,
    private val observeMeshChannelPeople: ObserveMeshChannelPeople,
    private val clearSelectedPrivatePeer: ClearSelectedPrivatePeer,
    private val resolveChatFallback: ResolveChatFallback,
    private val askForLocationAccess: AskForLocationAccess,
) : ViewModel() {
    val navigation = Channel<MainNavigation>(Channel.RENDEZVOUS)

    /** DM switches, in call order and never cut halfway (see [OrderedTransitions]). */
    private val dmSwitches = OrderedTransitions(viewModelScope)

    // Above init: the first state can be shown before the constructor is done.
    private val locationAsk = Mutex()

    val appTheme = MutableStateFlow(AppTheme.SYSTEM)

    private val _headerState = MutableStateFlow(HeaderState())
    val headerState: StateFlow<HeaderState> = _headerState.asStateFlow()
    private var latestUnreadPrivatePeer: String? = null

    init {
        viewModelScope.launch {
            observeUserState().collect { userState ->
                // A coroutine per state: a navigation nobody takes yet must not hold up the next one.
                viewModelScope.launch { showUserState(userState) }
            }
        }

        viewModelScope.launch {
            observeAppTheme().collect {
                appTheme.emit(it)
            }
        }

        viewModelScope.launch {
            observePowSettings().collect { powSettings ->
                _headerState.update {
                    it.copy(
                        powEnabled = powSettings.enabled,
                        powDifficulty = powSettings.difficulty,
                        isMining = powSettings.isMining
                    )
                }
            }
        }

        viewModelScope.launch {
            observeJoinedChannels().collect { channels ->
                _headerState.update { it.copy(joinedChannels = channels) }
            }
        }

        viewModelScope.launch {
            observeUserNickname().collect { nickname ->
                _headerState.update { it.copy(nickname = nickname) }
            }
        }

        viewModelScope.launch {
            observePrivateChats().collect { chats ->
                _headerState.update { current ->
                    val dmPeers = chats.keys
                    val nicknames = if (current.selectedLocationChannel !is BitchatChannel.Location) {
                        val dmNames = dmPeers.associateWith { peerID ->
                            val messages = chats[peerID].orEmpty()
                            val recentOther = messages.lastOrNull { it.sender != current.nickname }
                            recentOther?.sender ?: current.nicknameDirectory[peerID] ?: peerID.take(12)
                        }
                        dmNames + current.nicknameDirectory
                    } else {
                        current.nicknameDirectory
                    }
                    current.copy(nicknameDirectory = nicknames)
                }
            }
        }

        viewModelScope.launch {
            observeMeshChannelPeople().collect { people ->
                _headerState.update { it.copy(meshPeople = people) }
            }
        }

        viewModelScope.launch {
            observeUnreadPrivatePeers().collect { unreadPeers ->
                _headerState.update { it.copy(hasUnreadPrivateMessages = unreadPeers.isNotEmpty()) }
            }
        }

        viewModelScope.launch {
            observeLatestUnreadPrivatePeer().collect { latest ->
                latestUnreadPrivatePeer = latest
            }
        }

        viewModelScope.launch {
            observePeerSessionStates().collect { states ->
                _headerState.update { it.copy(peerSessionStates = states) }
            }
        }

        viewModelScope.launch {
            observeLocationServicesEnabled().collect { enabled ->
                _headerState.update { it.copy(locationServicesEnabled = enabled) }
            }
        }

        viewModelScope.launch {
            observePermissionState().collect { state ->
                _headerState.update { it.copy(permissionState = state) }
            }
        }

        viewModelScope.launch {
            observeCurrentChannelBookmarkState().collect { isBookmarked ->
                _headerState.update { it.copy(isCurrentChannelBookmarked = isBookmarked) }
            }
        }

        viewModelScope.launch {
            observeHasNotes().collect { hasNotes ->
                _headerState.update { it.copy(hasNotes = hasNotes) }
            }
        }

        viewModelScope.launch {
            observeChannelParticipants().collect { people ->
                _headerState.update { current ->
                    val isMeshChannel = current.isMeshChannel
                    val newNicknames = if (isMeshChannel) {
                        people.associate { it.id to it.displayName }
                    } else {
                        people.associate { "nostr_${it.id.take(16)}" to it.displayName }
                    }
                    val next = current.copy(
                        geohashPeople = people,
                        nicknameDirectory = newNicknames,
                    )
                    logConnectedPeersState(
                        reason = "channelParticipants",
                        channelDesc = describeChannel(current.selectedLocationChannel),
                        isMeshChannel = isMeshChannel,
                        connected = next.connectedPeers,
                        people = people
                    )
                    next
                }
            }
        }

        viewModelScope.launch {
            observeTorStatus().collect { torStatus ->
                _headerState.update {
                    it.copy(
                        torEnabled = torStatus.mode == TorMode.ON,
                        torRunning = torStatus.running,
                        torBootstrapPercent = torStatus.bootstrapPercent
                    )
                }
            }
        }

        viewModelScope.launch {
            observeFavorites().collect(::showFavorites)
        }
    }

    /** Asks first where the platform can still ask the user; the page is for everything else. */
    private suspend fun askForLocationOrShowPage() {
        // Whoever is asking shows what comes of the answer.
        if (!locationAsk.tryLock()) return
        val answered = try {
            askForLocationAccess()
        } finally {
            locationAsk.unlock()
        }
        if (answered) {
            saveUserStateAction(UserStateAction.Chat(BitchatChannel.Mesh))
        } else {
            navigation.send(LocationServicesDisabled)
        }
    }

    fun goToNextStep() {
        viewModelScope.launch { showUserState(getUserState()) }
    }

    private suspend fun showUserState(userState: UserState) {
        when (userState) {
            is UserState.Active -> {
                when (val activeState = userState.activeState) {
                    is ActiveState.Chat -> {
                        val channel = activeState.channel
                        println("user state is active chat, channel: $channel")
                        when (channel) {
                            is BitchatChannel.Location -> {
                                _headerState.update {
                                    it.copy(
                                        selectedLocationChannel = channel,
                                        selectedChannel = channel,
                                        selectedPrivatePeer = null,
                                        currentChannel = null,
                                    )
                                }
                            }

                            BitchatChannel.Mesh -> {
                                _headerState.update {
                                    it.copy(
                                        selectedLocationChannel = channel,
                                        selectedChannel = channel,
                                        selectedPrivatePeer = null,
                                        currentChannel = null,
                                    )
                                }
                            }

                            is BitchatChannel.NamedChannel -> {
                                _headerState.update {
                                    it.copy(
                                        selectedChannel = channel,
                                        currentChannel = channel.channelName,
                                        selectedPrivatePeer = null
                                    )
                                }
                            }

                            is BitchatChannel.MeshDM -> _headerState.update {
                                it.copy(
                                    selectedChannel = channel,
                                    currentChannel = channel.peerID,
                                    selectedPrivatePeer = channel.peerID,
                                )
                            }

                            is BitchatChannel.NostrDM -> _headerState.update {
                                it.copy(
                                    selectedChannel = channel,
                                    currentChannel = channel.peerID,
                                    selectedPrivatePeer = channel.peerID,
                                )
                            }

                            is BitchatChannel.Meshtastic -> _headerState.update {
                                it.copy(
                                    selectedChannel = channel,
                                    currentChannel = channel.nodeNum?.toString(16)?.padStart(8, '0'),
                                    selectedPrivatePeer = channel.nodeNum?.toString(16)?.padStart(8, '0'),
                                )
                            }
                        }
                        navigation.send(Chat(activeState.channel.toNavigationString()))
                    }

                    is ActiveState.LocationNotes -> navigation.send(LocationNotes)
                }
            }

            is UserState.BatteryOptimization -> navigation.send(OptimizationsSuggested(userState.status))
            UserState.BluetoothDisabled -> navigation.send(BluetoothDisabled)
            UserState.LocationServicesDisabled -> askForLocationOrShowPage()
            UserState.PermissionsRequired -> navigation.send(PermissionsRequest)
        }
    }

    /** Returns the job doing it, so a caller can order its next request after this one. */
    fun goBack(): Job =
        viewModelScope.launch {
            when (val userState = getUserState()) {
                UserState.PermissionsRequired,
                UserState.BluetoothDisabled,
                UserState.LocationServicesDisabled,
                is UserState.BatteryOptimization -> navigation.send(Back)

                is UserState.Active -> {
                    when (val activeState = userState.activeState) {
                        is ActiveState.Chat -> {
                            when (val channel = activeState.channel) {
                                is BitchatChannel.Location -> navigation.send(Back)
                                BitchatChannel.Mesh -> navigation.send(Back)
                                is BitchatChannel.NamedChannel -> saveUserStateAction(
                                    // Back stays in the channel: it goes where the user came from,
                                    // as /leave and the leave button do (see ResolveChatFallback).
                                    // Null names no channel, so the chat in view is the one left.
                                    UserStateAction.Chat(resolveChatFallback(null))
                                )

                                is BitchatChannel.MeshDM -> {
                                    println("private mesh dm, peer id: ${channel.peerID}")
                                    println("private mesh dm, header state: ${_headerState.value}")
                                    println("private mesh dm, header state selectedLocationChannel: ${_headerState.value.selectedLocationChannel}")
                                    println("private mesh dm, header state currentChannel: ${_headerState.value.currentChannel}")

                                    viewModelScope.launch {
                                        markPrivateChatRead(channel.peerID)
                                    }

                                    saveUserStateAction(
                                        UserStateAction.Chat(BitchatChannel.Mesh)
                                    )
                                }

                                is BitchatChannel.NostrDM -> {
                                    println("private nostr dm, peer id: ${channel.peerID}")
                                    println("private nostr dm, header state: ${_headerState.value}")
                                    println("private nostr dm, header state selectedLocationChannel: ${_headerState.value.selectedLocationChannel}")
                                    println("private nostr dm, header state currentChannel: ${_headerState.value.currentChannel}")

                                    viewModelScope.launch {
                                        markPrivateChatRead(channel.peerID)
                                    }

                                    val previous = activeState.previousChannel
                                    saveUserStateAction(
                                        UserStateAction.Chat(previous ?: BitchatChannel.Mesh)
                                    )
                                }

                                is BitchatChannel.Meshtastic -> {
                                    val previous = activeState.previousChannel
                                    saveUserStateAction(
                                        UserStateAction.Chat(previous ?: BitchatChannel.Meshtastic())
                                    )
                                }
                            }
                        }

                        is ActiveState.LocationNotes -> {
                            val previous = activeState.previousChannel
                            saveUserStateAction(
                                UserStateAction.Chat(previous ?: BitchatChannel.Mesh)
                            )
                        }
                    }
                }
            }
        }

    /**
     * Leaves the DM with [peerID] if that is the active chat, as [goBack] does (to the mesh, or a
     * Nostr DM's previous channel when that is not itself a DM); any other chat is left alone,
     * where [goBack] would move a named channel. When the active chat is not a DM but [peerID] is
     * still the selected private peer (a switch left half applied), clears that selection, so its
     * DMs stop counting as read. Applied after any DM switch asked for before it, never cut
     * halfway; returns the job doing it.
     */
    fun leaveDm(peerID: String): Job =
        dmSwitches.submit {
            val active = (getUserState() as? UserState.Active)?.activeState as? ActiveState.Chat
            when (val channel = active?.channel) {
                is BitchatChannel.MeshDM -> if (channel.peerID == peerID) {
                    markPrivateChatRead(channel.peerID)
                    saveUserStateAction(UserStateAction.Chat(BitchatChannel.Mesh))
                }
                is BitchatChannel.NostrDM -> if (channel.peerID == peerID) {
                    markPrivateChatRead(channel.peerID)
                    val previous = active.previousChannel?.takeUnless { it is BitchatChannel.MeshDM || it is BitchatChannel.NostrDM }
                    saveUserStateAction(UserStateAction.Chat(previous ?: BitchatChannel.Mesh))
                }
                else -> clearSelectedPrivatePeer(peerID)
            }
        }

    fun updateNickname(newNickname: String) {
        viewModelScope.launch {
            setUserNickname(newNickname)
        }
    }

    fun toggleSidebar() {
        _headerState.update { it.copy(showSidebar = !it.showSidebar) }
    }

    fun toggleFavorite(peerID: String) {
        viewModelScope.launch {
            val nickname = getCurrentNickname(peerID)
                ?: peerID

            toggleFavoriteUseCase(ToggleFavorite.Params(peerID = peerID, peerNickname = nickname))
        }
    }

    fun toggleBookmark(geohash: String) {
        viewModelScope.launch {
            toggleBookmarkUseCase(geohash)
        }
    }

    fun leaveNamedChannel(channelName: String) {
        viewModelScope.launch {
            val fallbackChannel = resolveChatFallback(BitchatChannel.NamedChannel(channelName))
            leaveChannel(channelName)
            saveUserStateAction(
                UserStateAction.Chat(fallbackChannel)
            )
        }
    }

    fun selectChannel(channelName: String) {
        viewModelScope.launch {
            saveUserStateAction(
                UserStateAction.Chat(BitchatChannel.NamedChannel(channelName))
            )
        }
    }

    /**
     * Returns the job doing it: joined, the DM is the active chat (completed exceptionally if it
     * failed). Applied after any DM switch asked for before it, and never cut halfway.
     */
    fun startGeohashDM(person: GeoPerson, sourceGeohash: String?): Job =
        dmSwitches.submit {
            saveUserStateAction(
                UserStateAction.NostrDM(
                    fullPubkey = person.id,
                    sourceGeohash = sourceGeohash,
                    displayName = person.displayName
                )
            )
        }

    /**
     * Returns the job doing it: joined, the DM is the active chat (completed exceptionally if it
     * failed). Applied after any DM switch asked for before it, and never cut halfway.
     */
    fun startMeshDM(peerID: String, nickname: String): Job =
        dmSwitches.submit {
            _headerState.update {
                it.copy(
                    nicknameDirectory = it.nicknameDirectory + (peerID to nickname)
                )
            }

            saveUserStateAction(
                UserStateAction.MeshDM(
                    peerID = peerID,
                    displayName = nickname,
                )
            )
        }

    fun showAppInfo() {
        viewModelScope.launch {
            navigation.send(Settings)
        }
    }

    fun showLocationChannels() {
        viewModelScope.launch {
            navigation.send(Locations)
        }
    }

    fun showLocationNotes() {
        viewModelScope.launch {
            saveUserStateAction(UserStateAction.LocationNotes)
        }
    }

    fun openLatestUnreadDM() {
        viewModelScope.launch {
            println("openLatestUnreadDM(), latestUnreadPrivatePeer: $latestUnreadPrivatePeer")
            latestUnreadPrivatePeer?.let { peerID ->
                if (peerID.startsWith("nostr_")) {
                    // Nostr DM - try to find the person in geohashPeople
                    val person = _headerState.value.geohashPeople.find {
                        "nostr_${it.id.take(16)}" == peerID
                    }

                    if (person != null) {
                        // Found in current geohash - use full person info
                        val sourceGeohash = _headerState.value.selectedLocationChannel.let { ch ->
                            when (ch) {
                                is BitchatChannel.Location -> ch.geohash
                                else -> null
                            }
                        }
                        startGeohashDM(person, sourceGeohash)
                    } else {
                        // person not in current geohash (might have left or DM from different location)
                        // pass just peerID - SaveUserStateAction will lookup the rest from ChatRepo
                        saveUserStateAction(
                            UserStateAction.NostrDM(
                                peerID = peerID
                            )
                        )
                    }
                } else {
                    val displayName = _headerState.value.peerNicknames[peerID]
                    saveUserStateAction(
                        UserStateAction.MeshDM(
                            peerID = peerID,
                            displayName = displayName,
                        )
                    )
                }
            }
        }
    }

    private fun showFavorites(favorites: Map<String, FavoriteRelationship>) {
        _headerState.update { current ->
            val favoriteState = buildFavoriteState(favorites, current.nicknameDirectory)
            current.copy(
                favoritePeers = favoriteState.favoritePeers,
                favoriteRelationships = favoriteState.favoriteRelationships,
                nicknameDirectory = favoriteState.peerNicknames
            )
        }
    }

    // What is saved with a favourite or a restored chat is the name the header shows, with its
    // precedence: reading the people list directly would let the sender of a chat's latest message
    // rename a conversation whose name is already known.
    private fun getCurrentNickname(peerID: String): String? {
        return _headerState.value.peerNicknames[peerID]
            ?: _headerState.value.geohashPeople.firstOrNull { it.id == peerID }?.displayName
    }

    /** The wipe under way, if any. */
    private var wipe: Job? = null

    /**
     * Wipes the user's data and starts again. Does nothing while a wipe is already running: a
     * second one would have the first to finish admit work again while stores were still being
     * cleared (see `ChatNotices.reset`), and a triple click is easy to repeat.
     */
    fun handleTripleClick() {
        if (wipe?.isActive == true) return
        wipe = viewModelScope.launch {
            clearAllData()
            goToNextStep()
        }
    }
}

private fun describeChannel(channel: BitchatChannel?): String = when (channel) {
    is BitchatChannel.Location -> "Location(${channel.level.name}:${channel.geohash.take(6)})"
    BitchatChannel.Mesh -> "Mesh"
    is BitchatChannel.MeshDM -> "MeshDM(${channel.peerID.take(12)})"
    is BitchatChannel.NostrDM -> {
        val sourceLabel = channel.sourceGeohash ?: "direct"
        "NostrDM(${channel.peerID.take(16)} / $sourceLabel)"
    }

    is BitchatChannel.NamedChannel -> "Named(${channel.channelName})"
    is BitchatChannel.Meshtastic -> {
        val nodeLabel = channel.nodeNum?.toString(16)?.padStart(8, '0') ?: "broadcast"
        "Meshtastic($nodeLabel)"
    }
    null -> "Unknown"
}

private fun logConnectedPeersState(
    reason: String,
    channelDesc: String,
    isMeshChannel: Boolean,
    connected: List<String>,
    people: List<GeoPerson>
) {
    val peopleSummary = people.take(6).joinToString(", ") { it.displayName }.ifEmpty { "none" }
    val connectedSummary = connected.take(6).joinToString(", ").ifEmpty { "none" }
    val morePeople = if (people.size > 6) " +${people.size - 6} more" else ""
    val moreConnected = if (connected.size > 6) " +${connected.size - 6} more" else ""
    println("[CONNECTED-PEERS] ${Clock.System.now()} reason=$reason channel=$channelDesc mesh=$isMeshChannel count=${connected.size} people=$peopleSummary$morePeople connected=$connectedSummary$moreConnected")
}

internal fun buildFavoriteState(
    favorites: Map<String, FavoriteRelationship>,
    currentPeerNicknames: Map<String, String>
): FavoriteState {
    val normalized = favorites.mapKeys { it.key.lowercase() }
    val favoritesOnly = normalized.filterValues { it.isFavorite }
    val favoritePeers = favoritesOnly.keys
    val favoriteNicknames = favoritesOnly.mapValues { it.value.peerNickname }
    val mergedNicknames = favoriteNicknames + currentPeerNicknames

    return FavoriteState(
        favoritePeers = favoritePeers.toSet(),
        favoriteRelationships = normalized,
        peerNicknames = mergedNicknames
    )
}

internal data class FavoriteState(
    val favoritePeers: Set<String>,
    val favoriteRelationships: Map<String, FavoriteRelationship>,
    val peerNicknames: Map<String, String>
)
