local callbacks = SMB_RuntimeHealthCallbacks
local player = SMB_RuntimeHealthPlayer
local VERSION = SMB_RuntimeHealthTestModule.EXPECTED_RUNTIME_VERSION

assert(type(callbacks.OnCreatePlayer) == "function")
assert(type(callbacks.OnPlayerUpdate) == "function")
assert(type(callbacks.OnServerCommand) == "function")

callbacks.OnCreatePlayer(0)
assert(#player.lines == 0)
assert(SMB_RuntimeHealthSentClient.module == "SMB_Runtime")
assert(SMB_RuntimeHealthSentClient.command == "HealthRequestV1")
local firstRequest = SMB_RuntimeHealthSentClient.payload
callbacks.OnServerCommand("SMB_Runtime", "HealthStatusV1", {
    protocolVersion = 1,
    requestId = firstRequest.requestId,
    playerNumber = 0,
    state = "healthy",
    code = "runtime_healthy",
    version = VERSION,
})
assert(#player.lines == 0)

SMB_RuntimeHealthReport =
    '{"version":"0.3.1","noGo":"false","bridgeInstalled":"true"}'
callbacks.OnCreatePlayer(0)
assert(player.lines[#player.lines]
    == "UI_SMB_Runtime_Health_LocalRepair")

SMB_RuntimeHealthReport =
    '{"version":"' .. VERSION .. '","noGo":"false","bridgeInstalled":"true"}'
local sentBeforeRetries = SMB_RuntimeHealthSentClientCount
callbacks.OnCreatePlayer(0)
local timeoutRequest = SMB_RuntimeHealthSentClient.payload
assert(SMB_RuntimeHealthSentClientCount == sentBeforeRetries + 1)
SMB_RuntimeHealthNow = 4000
callbacks.OnPlayerUpdate(player)
assert(SMB_RuntimeHealthSentClientCount == sentBeforeRetries + 2)
assert(SMB_RuntimeHealthSentClient.payload.requestId
    == timeoutRequest.requestId)
SMB_RuntimeHealthNow = 7000
callbacks.OnPlayerUpdate(player)
assert(SMB_RuntimeHealthSentClientCount == sentBeforeRetries + 3)
assert(SMB_RuntimeHealthSentClient.payload.requestId
    == timeoutRequest.requestId)
local linesBeforeTimeout = #player.lines
SMB_RuntimeHealthNow = 17000
callbacks.OnPlayerUpdate(player)
assert(SMB_RuntimeHealthSentClientCount == sentBeforeRetries + 3)
assert(#player.lines == linesBeforeTimeout)
SMB_RuntimeHealthNow = 47000
callbacks.OnPlayerUpdate(player)
assert(SMB_RuntimeHealthSentClientCount == sentBeforeRetries + 4)
assert(SMB_RuntimeHealthSentClient.payload.requestId
    == timeoutRequest.requestId)
assert(#player.lines == linesBeforeTimeout)
SMB_RuntimeHealthNow = 62000
callbacks.OnPlayerUpdate(player)
assert(player.lines[#player.lines]
    == "UI_SMB_Runtime_Health_ServerUnverified")
local linesAfterFirstReminder = #player.lines
SMB_RuntimeHealthNow = 78000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesAfterFirstReminder)
assert(SMB_RuntimeHealthSentClientCount == sentBeforeRetries + 5)
callbacks.OnServerCommand("SMB_Runtime", "HealthStatusV1", {
    protocolVersion = 1,
    requestId = timeoutRequest.requestId,
    playerNumber = 0,
    state = "healthy",
    code = "runtime_healthy",
    version = VERSION,
})
SMB_RuntimeHealthNow = 400000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesAfterFirstReminder)
assert(SMB_RuntimeHealthSentClientCount == sentBeforeRetries + 5)

callbacks.OnCreatePlayer(0)
local lateRequest = SMB_RuntimeHealthSentClient.payload
SMB_RuntimeHealthNow = 403000
callbacks.OnPlayerUpdate(player)
SMB_RuntimeHealthNow = 406000
callbacks.OnPlayerUpdate(player)
SMB_RuntimeHealthNow = 416000
callbacks.OnPlayerUpdate(player)
local linesBeforeLate = #player.lines
callbacks.OnServerCommand("SMB_Runtime", "HealthStatusV1", {
    protocolVersion = 1,
    requestId = lateRequest.requestId,
    playerNumber = 0,
    state = "healthy",
    code = "runtime_healthy",
    version = VERSION,
})
SMB_RuntimeHealthNow = 470000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeLate)

callbacks.OnCreatePlayer(0)
local repairRequest = SMB_RuntimeHealthSentClient.payload
callbacks.OnServerCommand("SMB_Runtime", "HealthStatusV1", {
    protocolVersion = 1,
    requestId = repairRequest.requestId,
    playerNumber = 0,
    state = "repair_required",
    code = "runtime_version_mismatch",
    version = "0.3.1",
})
assert(player.lines[#player.lines]
    == "UI_SMB_Runtime_Health_ServerRepair")
assert(timeoutRequest.requestId ~= repairRequest.requestId)

local OLD_REPORT = '{"version":"0.3.1","noGo":"false","bridgeInstalled":"true"}'
local HEALTHY_REPORT = '{"version":"' .. VERSION .. '","noGo":"false","bridgeInstalled":"true"}'
local BUILD_REPORT = '{"version":"' .. VERSION .. '","noGo":"true","bridgeInstalled":"true",'
    .. '"lastError":"game_profile_not_certified:ABC"}'
local multiplayer = isClient
isClient = function()
    return false
end

SMB_RuntimeHealthNow = 1000000
SMB_RuntimeHealthReport = OLD_REPORT
local linesBeforeCadence = #player.lines
callbacks.OnCreatePlayer(0)
assert(#player.lines == linesBeforeCadence + 1)
assert(player.lines[#player.lines] == "UI_SMB_Runtime_Health_LocalRepair")
SMB_RuntimeHealthNow = 1012000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeCadence + 1)
SMB_RuntimeHealthNow = 1014999
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeCadence + 1)
SMB_RuntimeHealthNow = 1015000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeCadence + 2)
assert(player.lines[#player.lines] == "UI_SMB_Runtime_Health_LocalRepair")
SMB_RuntimeHealthNow = 1614999
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeCadence + 2)
SMB_RuntimeHealthNow = 1615000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeCadence + 3)

SMB_RuntimeHealthReport = BUILD_REPORT
callbacks.OnCreatePlayer(0)
assert(player.lines[#player.lines] == "UI_SMB_Runtime_Health_LocalGameBuild")

isClient = multiplayer
SMB_RuntimeHealthActiveMods = { "SMB_Runtime" }
SMB_RuntimeHealthReport = OLD_REPORT
local linesBeforeSilence = #player.lines
local sentBeforeSilence = SMB_RuntimeHealthSentClientCount
callbacks.OnCreatePlayer(0)
SMB_RuntimeHealthNow = 2400000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeSilence)
assert(SMB_RuntimeHealthSentClientCount == sentBeforeSilence)
SMB_RuntimeHealthActiveMods = { "SMB_Runtime", "SMB_Tattoo" }

local menu = callbacks.OnMainMenuEnter
assert(type(menu) == "function")
SMB_RuntimeHealthReport = HEALTHY_REPORT
menu()
assert(#SMB_RuntimeHealthNotices == 0)

local status = smbRuntimeGetStatus
smbRuntimeGetStatus = nil
menu()
assert(#SMB_RuntimeHealthNotices == 1)
local notice = SMB_RuntimeHealthNotices[1]
local folder = "C:\\Steam\\workshop\\content\\108600\\3771291698\\mods\\SMB_Runtime\\Tools\\Windows"
assert(notice.yesno == true and notice.added == true and notice.onTop == true)
assert(notice.yesText == "UI_SMB_Runtime_Notice_OpenFolder" and notice.noText == "UI_Close")
assert(string.find(notice.text, "UI_SMB_Runtime_Notice_NotActive", 1, true) ~= nil)
assert(string.find(notice.text, "UI_SMB_Runtime_Notice_Steps", 1, true) ~= nil)
assert(string.find(notice.text, folder, 1, true) ~= nil)
assert(notice.yes.width > 100 and notice.yes.x == notice.width / 2 - notice.yes.width - 5)
assert(notice.no.x == notice.width / 2 + 5)
menu()
assert(#SMB_RuntimeHealthNotices == 1)
notice:click("NO")
assert(#SMB_RuntimeHealthOpenedFolders == 0)
menu()
assert(#SMB_RuntimeHealthNotices == 2)
SMB_RuntimeHealthNotices[2]:click("YES")
assert(#SMB_RuntimeHealthOpenedFolders == 1 and SMB_RuntimeHealthOpenedFolders[1] == folder)
smbRuntimeGetStatus = status

SMB_RuntimeHealthReport = BUILD_REPORT
menu()
local buildNotice = SMB_RuntimeHealthNotices[3]
assert(buildNotice.yesno == false)
assert(string.find(buildNotice.text, "UI_SMB_Runtime_Notice_GameBuild", 1, true) ~= nil)
assert(string.find(buildNotice.text, "UI_SMB_Runtime_Notice_Steps", 1, true) == nil)
assert(string.find(buildNotice.text, "Tools", 1, true) == nil)
buildNotice:click("OK")
assert(#SMB_RuntimeHealthOpenedFolders == 1)

SMB_RuntimeHealthReport = OLD_REPORT
menu()
assert(string.find(SMB_RuntimeHealthNotices[4].text, "UI_SMB_Runtime_Notice_Version", 1, true) ~= nil)
SMB_RuntimeHealthNotices[4]:click("NO")

SMB_RuntimeHealthActiveMods = { "SMB_Runtime" }
menu()
assert(#SMB_RuntimeHealthNotices == 4)
SMB_RuntimeHealthActiveMods = { "SMB_Runtime", "SMB_Tattoo" }
SMB_RuntimeHealthRequires = { SMB_Tattoo = { "\\SMB_Runtime" } }
menu()
assert(#SMB_RuntimeHealthNotices == 5)
SMB_RuntimeHealthNotices[5]:click("NO")

function getModStorage()
    return nil
end
smbRuntimeGetStatus = nil
menu()
assert(#SMB_RuntimeHealthNotices == 6)
local refusedNotice = SMB_RuntimeHealthNotices[6]
assert(refusedNotice.yesno == false)
assert(string.find(refusedNotice.text, "UI_SMB_Runtime_Notice_Steps", 1, true) ~= nil)
assert(string.find(refusedNotice.text, "UI_SMB_Runtime_Notice_Folder", 1, true) ~= nil)
assert(string.find(refusedNotice.text, folder, 1, true) ~= nil)
refusedNotice:click("OK")
assert(#SMB_RuntimeHealthOpenedFolders == 1)
smbRuntimeGetStatus = status
getModStorage = nil

local function moduleReport(issues)
    return '{"version":"' .. VERSION .. '","noGo":"false","bridgeInstalled":"true",'
        .. '"moduleIssues":"' .. issues .. '"}'
end
local TATTOO_ISSUE = "com.simbaproduz.tattoo|SMB_Tattoo|foreign_piece|zombie/core/skinnedmodel/DeadBodyAtlas"
local SHADOW_ISSUE = "com.simbaproduz.shadow|SMB_SHADOW|load_order|zombie/iso/fboRenderChunk/FBORenderCell"

SMB_RuntimeHealthReport = moduleReport(TATTOO_ISSUE)
local noticesBefore = #SMB_RuntimeHealthNotices
menu()
assert(#SMB_RuntimeHealthNotices == noticesBefore + 1)
local moduleNotice = SMB_RuntimeHealthNotices[#SMB_RuntimeHealthNotices]
assert(moduleNotice.yesno == false and moduleNotice.added == true and moduleNotice.onTop == true)
assert(string.find(moduleNotice.text, "UI_SMB_Runtime_Module_Title", 1, true) ~= nil)
assert(string.find(moduleNotice.text, "UI_SMB_Runtime_Module_ForeignPiece(SMB Tattoo)", 1, true) ~= nil)
assert(string.find(moduleNotice.text, "UI_SMB_Runtime_Module_Piece(DeadBodyAtlas)", 1, true) ~= nil)
assert(string.find(moduleNotice.text, "UI_SMB_Runtime_Module_Steps", 1, true) ~= nil)
assert(string.find(moduleNotice.text, "INSTALL", 1, true) == nil)
menu()
assert(#SMB_RuntimeHealthNotices == noticesBefore + 1)
moduleNotice:click("OK")

SMB_RuntimeHealthReport = moduleReport(SHADOW_ISSUE)
menu()
assert(#SMB_RuntimeHealthNotices == noticesBefore + 1)

SMB_RuntimeHealthActiveMods = { "SMB_Runtime", "SMB_Tattoo", "SMB_SHADOW" }
SMB_RuntimeHealthRequires = { SMB_Tattoo = { "SMB_Runtime" }, SMB_SHADOW = { "SMB_Runtime" } }
SMB_RuntimeHealthReport = moduleReport(TATTOO_ISSUE .. ";" .. SHADOW_ISSUE)
menu()
local twoNotice = SMB_RuntimeHealthNotices[#SMB_RuntimeHealthNotices]
assert(#SMB_RuntimeHealthNotices == noticesBefore + 2)
assert(string.find(twoNotice.text, "UI_SMB_Runtime_Module_ForeignPiece(SMB Tattoo)", 1, true) ~= nil)
assert(string.find(twoNotice.text, "UI_SMB_Runtime_Module_LoadOrder(SMB SHADOW)", 1, true) ~= nil)
assert(string.find(twoNotice.text, "UI_SMB_Runtime_Module_Piece(FBORenderCell)", 1, true) ~= nil)
twoNotice:click("OK")

isClient = function()
    return false
end
SMB_RuntimeHealthNow = 5000000
SMB_RuntimeHealthReport = moduleReport(TATTOO_ISSUE .. ";" .. SHADOW_ISSUE)
local linesBeforeModules = #player.lines
callbacks.OnCreatePlayer(0)
assert(#player.lines == linesBeforeModules + 1)
assert(player.lines[#player.lines] == "UI_SMB_Runtime_Module_WorldMany(SMB Tattoo,1)")
SMB_RuntimeHealthNow = 5004000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeModules + 1)
SMB_RuntimeHealthNow = 5006999
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeModules + 1)
SMB_RuntimeHealthNow = 5007000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeModules + 2)
assert(player.lines[#player.lines] == "UI_SMB_Runtime_Module_WorldMany(SMB Tattoo,1)")
SMB_RuntimeHealthNow = 5050000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeModules + 2)

SMB_RuntimeHealthReport = HEALTHY_REPORT
SMB_RuntimeHealthNow = 6000000
local linesBeforeLate = #player.lines
callbacks.OnCreatePlayer(0)
assert(#player.lines == linesBeforeLate)
SMB_RuntimeHealthReport = moduleReport(SHADOW_ISSUE)
SMB_RuntimeHealthNow = 6002000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeLate)
SMB_RuntimeHealthNow = 6005000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeLate + 1)
assert(player.lines[#player.lines] == "UI_SMB_Runtime_Module_WorldOne(SMB SHADOW)")
SMB_RuntimeHealthNow = 6011000
callbacks.OnPlayerUpdate(player)
assert(#player.lines == linesBeforeLate + 1)

isClient = multiplayer
SMB_RuntimeHealthActiveMods = { "SMB_Runtime", "SMB_Tattoo", "SMB_SHADOW" }
SMB_RuntimeHealthReport = moduleReport("|SMB_SHADOW|discovery_limit|")
menu()
local leftNotice = SMB_RuntimeHealthNotices[#SMB_RuntimeHealthNotices]
assert(string.find(leftNotice.text, "UI_SMB_Runtime_Module_DiscoveryLimit(SMB SHADOW)", 1, true) ~= nil)
assert(string.find(leftNotice.text, "UI_SMB_Runtime_Module_Piece", 1, true) == nil)
leftNotice:click("OK")
isClient = function()
    return false
end
SMB_RuntimeHealthActiveMods = { "SMB_Runtime", "SMB_Tattoo" }
SMB_RuntimeHealthNow = 7000000
local linesBeforeInactive = #player.lines
callbacks.OnCreatePlayer(0)
assert(#player.lines == linesBeforeInactive)
isClient = multiplayer

print("SMB_RUNTIME_HEALTH_CLIENT_PASS")
