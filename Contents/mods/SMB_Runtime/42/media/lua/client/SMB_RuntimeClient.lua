--        __     __
-- _|_   (_ ||\/|__) /\ _ _ _ _|   _
--  |    __)||  |__)/--|_| (_(_||_|/_
--                     |

local SMB_RuntimeClientModId = "SMB_Runtime" -- Active mods that still require this ID keep the subscription.
local SMB_RuntimeClientRemovalFolder = "Tools/Windows" -- UNINSTALL.cmd lives here inside the Runtime mod folder.
local SMB_RuntimeClientNoticeWidth = 620 -- Main menu notice width; the vanilla modal grows to fit its text.
local SMB_RuntimeClientNoticeHeight = 200 -- Initial main menu notice height before the text sets it.
local SMB_RuntimeClientNotice = nil -- The open main menu notice, at most one at a time.
local SMB_RuntimeClientShown = false -- The notice is shown once per game start.

local function smbRuntimeClientModIdOf(value)
    local id = string.gsub(tostring(value), "^\\", "")
    return id
end

local function smbRuntimeClientRequiresRuntime(modInfo)
    if modInfo == nil or modInfo.getRequire == nil then
        return false
    end
    local accepted, requires = pcall(modInfo.getRequire, modInfo)
    if not accepted or requires == nil then
        return false
    end
    for index = 0, requires:size() - 1 do
        if smbRuntimeClientModIdOf(requires:get(index)) == SMB_RuntimeClientModId then
            return true
        end
    end
    return false
end

local function smbRuntimeClientModName(modInfo, modId)
    if modInfo == nil or modInfo.getName == nil then
        return modId
    end
    local accepted, name = pcall(modInfo.getName, modInfo)
    if not accepted or name == nil or tostring(name) == "" then
        return modId
    end
    return tostring(name)
end

local function smbRuntimeClientDependents()
    local names = {}
    if type(getActivatedMods) ~= "function" or type(getModInfoByID) ~= "function" then
        return names
    end
    local accepted, mods = pcall(getActivatedMods)
    if not accepted or mods == nil then
        return names
    end
    for index = 0, mods:size() - 1 do
        local id = smbRuntimeClientModIdOf(mods:get(index))
        if id ~= SMB_RuntimeClientModId then
            local info = getModInfoByID(id)
            if smbRuntimeClientRequiresRuntime(info) then
                names[#names + 1] = smbRuntimeClientModName(info, id)
            end
        end
    end
    return names
end

local function smbRuntimeClientIsWindows()
    return type(isSystemWindows) == "function" and isSystemWindows() == true
end

local function smbRuntimeClientRemovalPath()
    if type(getModInfoByID) ~= "function" then
        return nil
    end
    local info = getModInfoByID(SMB_RuntimeClientModId)
    if info == nil or info.getDir == nil then
        return nil
    end
    local accepted, dir = pcall(info.getDir, info)
    if not accepted or dir == nil then
        return nil
    end
    dir = tostring(dir)
    local separator = "/"
    if string.find(dir, "\\", 1, true) ~= nil then
        separator = "\\"
    end
    local folder = string.gsub(SMB_RuntimeClientRemovalFolder, "/", separator)
    return dir .. separator .. folder
end

local function smbRuntimeClientFolderOpenAllowed()
    if type(getModStorage) == "function" then
        return false, "refused_to_mods"
    end
    if type(showFolderInDesktop) ~= "function" then
        return false, "missing"
    end
    if not smbRuntimeClientIsWindows() then
        return false, "not_windows"
    end
    if type(isDesktopOpenSupported) ~= "function" or not isDesktopOpenSupported() then
        return false, "desktop_unsupported"
    end
    return true, "available"
end

local function smbRuntimeClientOpenFolder(path)
    local allowed = smbRuntimeClientFolderOpenAllowed()
    if path == nil or not allowed then
        return false
    end
    local accepted, detail = pcall(showFolderInDesktop, path)
    print("[SMB Runtime] Removal folder opened=" .. tostring(accepted)
        .. " path=" .. tostring(path)
        .. (accepted and "" or (" detail=" .. tostring(detail))))
    return accepted
end

local function smbRuntimeClientOnNoticeClick(target, button, path)
    SMB_RuntimeClientNotice = nil
    if button ~= nil and button.internal == "YES" then
        smbRuntimeClientOpenFolder(path)
    end
end

local function smbRuntimeClientNoticeText(windows, dependents, path)
    local text = " <SIZE:medium> " .. getText("UI_SMB_Runtime_Discontinued_Title")
        .. " <LINE> <SIZE:small> <LINE> " .. getText("UI_SMB_Runtime_Discontinued_Body")
        .. " <LINE> <LINE> "
    local names = table.concat(dependents, ", ")
    if windows and #dependents > 0 then
        text = text .. getText("UI_SMB_Runtime_Discontinued_StepsKeep", names)
    elseif windows then
        text = text .. getText("UI_SMB_Runtime_Discontinued_Steps")
    elseif #dependents > 0 then
        text = text .. getText("UI_SMB_Runtime_Discontinued_OtherKeep", names)
    else
        text = text .. getText("UI_SMB_Runtime_Discontinued_Other")
    end
    if windows and path ~= nil then
        text = text .. " <LINE> <LINE> " .. getText("UI_SMB_Runtime_Discontinued_Folder")
            .. " <LINE> " .. path
    end
    return text
end

local function smbRuntimeClientShowNotice()
    if SMB_RuntimeClientShown or SMB_RuntimeClientNotice ~= nil or ISModalRichText == nil then
        return false
    end
    SMB_RuntimeClientShown = true
    local windows = smbRuntimeClientIsWindows()
    local dependents = smbRuntimeClientDependents()
    local path = nil
    if windows then
        path = smbRuntimeClientRemovalPath()
    end
    local folderAllowed, folderReason = smbRuntimeClientFolderOpenAllowed()
    local canOpen = path ~= nil and folderAllowed
    local width = SMB_RuntimeClientNoticeWidth
    local height = SMB_RuntimeClientNoticeHeight
    local notice = ISModalRichText:new(
        getCore():getScreenWidth() / 2 - width / 2,
        getCore():getScreenHeight() / 2 - height / 2,
        width, height, smbRuntimeClientNoticeText(windows, dependents, path), canOpen,
        nil, smbRuntimeClientOnNoticeClick, nil, path)
    if canOpen then
        notice.yesText = "UI_SMB_Runtime_Discontinued_OpenFolder"
        notice.noText = "UI_Close"
    end
    notice:initialise()
    local openButton = notice.yes
    local closeButton = notice["no"]
    if canOpen and openButton ~= nil and closeButton ~= nil then
        openButton:setWidthToTitle(openButton.width)
        closeButton:setWidthToTitle(closeButton.width)
        openButton:setX(notice.width / 2 - openButton.width - 5)
        closeButton:setX(notice.width / 2 + 5)
    end
    notice:addToUIManager()
    notice:setAlwaysOnTop(true)
    if JoypadState ~= nil and JoypadState.getMainMenuJoypad ~= nil then
        local joypadData = JoypadState.getMainMenuJoypad()
        if joypadData then
            joypadData.focus = notice
            updateJoypadFocus(joypadData)
        end
    end
    SMB_RuntimeClientNotice = notice
    print("[SMB Runtime] Discontinued notice shown windows=" .. tostring(windows)
        .. " dependents=" .. tostring(#dependents)
        .. " folder=" .. tostring(path)
        .. " button=" .. tostring(canOpen)
        .. " folderOpen=" .. tostring(folderReason))
    return true
end

local function smbRuntimeClientOnMainMenuEnter()
    local accepted, detail = pcall(smbRuntimeClientShowNotice)
    if not accepted then
        print("[SMB Runtime] Discontinued notice failed detail=" .. tostring(detail))
    end
end

Events.OnMainMenuEnter.Add(smbRuntimeClientOnMainMenuEnter)
