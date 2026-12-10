--        __     __
-- _|_   (_ ||\/|__) /\ _ _ _ _|   _
--  |    __)||  |__)/--|_| (_(_||_|/_
--                     |

local SMB_RuntimeServerLogged = false -- The removal note is printed once per server start.

local function smbRuntimeServerOnServerStarted()
    if SMB_RuntimeServerLogged then
        return
    end
    SMB_RuntimeServerLogged = true
    print("[SMB Runtime] Discontinued: the SMB mods now use ZombieBuddy and this last version only carries the removal tools. "
        .. "Stop the server and run Tools/Linux/UNINSTALL.sh.txt with bash (Linux) or Tools/Windows/UNINSTALL.cmd "
        .. "-Target Dedicated (Windows) from the SMB Runtime mod folder, then remove SMB_Runtime from Mods= and "
        .. "3771291698 from WorkshopItems=.")
end

Events.OnServerStarted.Add(smbRuntimeServerOnServerStarted)
