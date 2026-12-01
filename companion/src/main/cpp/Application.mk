# As hev-socks5-tunnel's Application.mk; the ABIs and the platform come from companion/build.gradle.kts.
APP_CFLAGS := -O3
APP_SUPPORT_FLEXIBLE_PAGE_SIZES := true
# Windows caps a command line at 8,191 characters; lwIP's archive step lists ~80 long object paths. List files
# (@file) keep each command short there. Other hosts don't need them.
ifeq ($(HOST_OS),windows)
APP_SHORT_COMMANDS := true
endif
