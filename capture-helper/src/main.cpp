// SPDX-License-Identifier: GPL-2.0-only
//
// Proxima capture helper (receive-only monitor mode for RTL8812BU/RTL8822BU adapters).
//
// Started by the Proxima app as a separate process:
//   libproxima_capture.so --socket <abstract name> --lockdir <dir> --channel <n>
//
// Protocol over the app's abstract AF_UNIX stream socket:
//   1. the app sends 1 byte with the adapter's USB file descriptor attached (SCM_RIGHTS);
//   2. the helper sends records:  'P' 'X' type(u8) 0(u8) length(u32 LE) payload[length]
//        type 1 = frame:  rssiA(i8) rssiB(i8) channel(u8) flags(u8) tsfl(u32) rate(u16) bw(u8) 0(u8)
//                         then the 802.11 frame without FCS (flags bit0 = FCS error)
//        type 2 = status: UTF-8 text ("ready ...", "channel N", "stats ...")
//        type 3 = error:  UTF-8 text, then the helper exits
//   3. the app sends 4-byte commands: cmd(u8) channel(u8) width(u8) 0(u8)
//        cmd 1 = set channel (full retune), 2 = fast hop (same band/width), 3 = stop
//
// The helper never transmits: it calls no TX API, and only receive paths are used.

#include <atomic>
#include <chrono>
#include <cerrno>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#include <libusb.h>

#include "IRadio.h"
#include "RxPacket.h"
#include "SelectedChannel.h"
#include "UsbDeviceLock.h"
#include "UsbOpen.h"
#include "WiFiDriver.h"
#include "logger.h"

namespace {

constexpr uint8_t kTypeFrame = 1;
constexpr uint8_t kTypeStatus = 2;
constexpr uint8_t kTypeError = 3;
constexpr uint8_t kCmdSetChannel = 1;
constexpr uint8_t kCmdFastHop = 2;
constexpr uint8_t kCmdStop = 3;
constexpr int8_t kNoRssi = 127;

int g_sock = -1;
std::mutex g_write_mu;
std::atomic<uint64_t> g_frames{0};
std::atomic<uint64_t> g_dropped{0};
std::atomic<uint8_t> g_channel{0};

void put_u32(uint8_t* p, uint32_t v) {
  p[0] = v & 0xff; p[1] = (v >> 8) & 0xff; p[2] = (v >> 16) & 0xff; p[3] = (v >> 24) & 0xff;
}

// Writes one record. Frames are dropped (not queued) when the socket buffer is full, so the
// RX path never blocks on a slow reader; status and error records always go through.
bool send_record(uint8_t type, const uint8_t* head, size_t head_len, const uint8_t* body, size_t body_len,
                 bool may_drop) {
  if (g_sock < 0) return false;
  uint8_t hdr[8] = {'P', 'X', type, 0, 0, 0, 0, 0};
  put_u32(hdr + 4, static_cast<uint32_t>(head_len + body_len));
  std::vector<uint8_t> buf;
  buf.reserve(sizeof hdr + head_len + body_len);
  buf.insert(buf.end(), hdr, hdr + sizeof hdr);
  if (head_len) buf.insert(buf.end(), head, head + head_len);
  if (body_len) buf.insert(buf.end(), body, body + body_len);

  std::lock_guard<std::mutex> lk(g_write_mu);
  size_t off = 0;
  const int flags = MSG_NOSIGNAL | (may_drop ? MSG_DONTWAIT : 0);
  while (off < buf.size()) {
    ssize_t n = ::send(g_sock, buf.data() + off, buf.size() - off, flags);
    if (n < 0) {
      if (errno == EINTR) continue;
      if ((errno == EAGAIN || errno == EWOULDBLOCK) && may_drop && off == 0) {
        g_dropped.fetch_add(1, std::memory_order_relaxed);
        return true;
      }
      if (errno == EAGAIN || errno == EWOULDBLOCK) {  // a partial record must be finished
        usleep(200);
        continue;
      }
      return false;
    }
    off += static_cast<size_t>(n);
  }
  return true;
}

void send_text(uint8_t type, const std::string& s) {
  std::fprintf(stderr, "proxima-capture: %s %s\n", type == 3 ? "ERROR" : "status", s.c_str());
  std::fflush(stderr);
  send_record(type, nullptr, 0, reinterpret_cast<const uint8_t*>(s.data()), s.size(), false);
}

void note(const std::string& s) {
  std::fprintf(stderr, "proxima-capture: %s\n", s.c_str());
  std::fflush(stderr);
}

int8_t to_dbm(uint8_t raw) {
  // Realtek PHY status reports path power as PWDB; dBm = raw - 110 (devourer RxQuality.h).
  if (raw == 0) return kNoRssi;
  int v = static_cast<int>(raw) - 110;
  // outside this range the PHY report holds no real measurement (seen on-air: +20 and -109 dBm)
  if (v < -100 || v > -10) return kNoRssi;
  return static_cast<int8_t>(v);
}

void on_packet(const Packet& p) {
  const auto& a = p.RxAtrib;
  size_t len = p.Data.size();
  if (a.fcs_present && len >= 4) len -= 4;
  if (len < 10) return;  // shorter than any 802.11 header we use
  uint8_t head[12] = {};
  head[0] = static_cast<uint8_t>(a.physt ? to_dbm(a.rssi[0]) : kNoRssi);
  head[1] = static_cast<uint8_t>(a.physt ? to_dbm(a.rssi[1]) : kNoRssi);
  head[2] = g_channel.load(std::memory_order_relaxed);
  head[3] = static_cast<uint8_t>((a.crc_err ? 1 : 0));
  put_u32(head + 4, a.tsfl);
  head[8] = a.data_rate & 0xff;
  head[9] = (a.data_rate >> 8) & 0xff;
  head[10] = a.bw;
  g_frames.fetch_add(1, std::memory_order_relaxed);
  send_record(kTypeFrame, head, sizeof head, p.Data.data(), len, true);
}

int connect_abstract(const std::string& name) {
  int s = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
  if (s < 0) return -1;
  sockaddr_un addr{};
  addr.sun_family = AF_UNIX;
  if (name.size() + 1 > sizeof(addr.sun_path)) { ::close(s); return -1; }
  addr.sun_path[0] = '\0';  // abstract namespace, as Android's LocalServerSocket uses
  std::memcpy(addr.sun_path + 1, name.data(), name.size());
  socklen_t alen = static_cast<socklen_t>(offsetof(sockaddr_un, sun_path) + 1 + name.size());
  if (::connect(s, reinterpret_cast<sockaddr*>(&addr), alen) != 0) { ::close(s); return -1; }
  int sz = 4 * 1024 * 1024;
  ::setsockopt(s, SOL_SOCKET, SO_SNDBUF, &sz, sizeof sz);
  return s;
}

int receive_fd(int s) {
  char byte = 0;
  iovec iov{&byte, 1};
  alignas(cmsghdr) char ctrl[CMSG_SPACE(sizeof(int))];
  msghdr msg{};
  msg.msg_iov = &iov;
  msg.msg_iovlen = 1;
  msg.msg_control = ctrl;
  msg.msg_controllen = sizeof ctrl;
  ssize_t n;
  do { n = ::recvmsg(s, &msg, MSG_CMSG_CLOEXEC); } while (n < 0 && errno == EINTR);
  if (n <= 0) return -1;
  for (cmsghdr* c = CMSG_FIRSTHDR(&msg); c; c = CMSG_NXTHDR(&msg, c)) {
    if (c->cmsg_level == SOL_SOCKET && c->cmsg_type == SCM_RIGHTS) {
      int fd = -1;
      std::memcpy(&fd, CMSG_DATA(c), sizeof fd);
      return fd;
    }
  }
  return -1;
}

bool read_exact(int s, uint8_t* p, size_t n) {
  size_t off = 0;
  while (off < n) {
    ssize_t r = ::recv(s, p + off, n - off, 0);
    if (r < 0 && errno == EINTR) continue;
    if (r <= 0) return false;
    off += static_cast<size_t>(r);
  }
  return true;
}

ChannelWidth_t width_from(uint8_t w) {
  switch (w) {
    case 1: return CHANNEL_WIDTH_40;
    case 2: return CHANNEL_WIDTH_80;
    default: return CHANNEL_WIDTH_20;
  }
}

bool valid_channel(int ch) {
  if (ch >= 1 && ch <= 14) return true;
  return ch >= 32 && ch <= 177;
}

}  // namespace

int main(int argc, char** argv) {
  std::signal(SIGPIPE, SIG_IGN);
  std::string sock_name, lock_dir;
  int channel = 6;
  for (int i = 1; i + 1 < argc; i += 2) {
    std::string k = argv[i];
    if (k == "--socket") sock_name = argv[i + 1];
    else if (k == "--lockdir") lock_dir = argv[i + 1];
    else if (k == "--channel") channel = std::atoi(argv[i + 1]);
  }
  if (sock_name.empty() || !valid_channel(channel)) {
    std::fprintf(stderr, "usage: %s --socket <name> --lockdir <dir> --channel <n>\n", argv[0]);
    return 2;
  }

  g_sock = connect_abstract(sock_name);
  if (g_sock < 0) {
    std::fprintf(stderr, "connect(%s) failed: %s\n", sock_name.c_str(), std::strerror(errno));
    return 3;
  }
  note("connected to the app; waiting for the USB descriptor");
  int usb_fd = receive_fd(g_sock);
  if (usb_fd < 0) {
    send_text(kTypeError, "no USB file descriptor received");
    return 4;
  }

  note("got USB descriptor " + std::to_string(usb_fd));
  auto logger = std::make_shared<Logger>();
  logger->set_level(Logger::Level::Info);

  // Android: no device discovery (the app owns enumeration) and the weak-authority path
  // that accepts an app-sandboxed usbfs descriptor. Both must precede libusb_init.
  libusb_set_option(nullptr, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);
  libusb_set_option(nullptr, LIBUSB_OPTION_WEAK_AUTHORITY);
  libusb_context* ctx = nullptr;
  int rc = libusb_init(&ctx);
  if (rc < 0) {
    send_text(kTypeError, std::string("libusb_init failed: ") + libusb_error_name(rc));
    return 5;
  }
  libusb_set_option(ctx, LIBUSB_OPTION_LOG_LEVEL, LIBUSB_LOG_LEVEL_WARNING);

  libusb_device_handle* handle = nullptr;
  rc = libusb_wrap_sys_device(ctx, static_cast<intptr_t>(usb_fd), &handle);
  if (rc != 0 || handle == nullptr) {
    send_text(kTypeError, std::string("libusb_wrap_sys_device failed: ") + libusb_error_name(rc));
    libusb_exit(ctx);
    return 6;
  }

  note("libusb wrapped the adapter; claiming interface 0");
  std::shared_ptr<devourer::UsbDeviceLock> usb_lock;
  // No USB reset: an app-owned descriptor can't survive re-enumeration.
  rc = devourer::claim_interface_reset_reopen(ctx, handle, logger, false, usb_lock, lock_dir);
  if (rc != 0) {
    send_text(kTypeError, "the adapter is busy or could not be claimed (" + std::to_string(rc) + ")");
    libusb_close(handle);
    libusb_exit(ctx);
    return 7;
  }

  note("claimed; creating the driver for this chip");
  std::unique_ptr<IRadio> radio;
  try {
    WiFiDriver driver(logger);
    radio = driver.CreateRadio(handle, ctx, usb_lock, devourer::DeviceConfig{});
  } catch (const std::exception& e) {
    send_text(kTypeError, std::string("driver error: ") + e.what());
  }
  if (!radio) {
    send_text(kTypeError, "unsupported adapter: this build drives RTL8812BU/RTL8822BU chips only");
    libusb_release_interface(handle, 0);
    libusb_close(handle);
    libusb_exit(ctx);
    return 8;
  }

  note("driver created; bringing the chip up (firmware, calibration) on channel " + std::to_string(channel));
  SelectedChannel sel{static_cast<uint8_t>(channel), 0, CHANNEL_WIDTH_20, 0};
  try {
    radio->InitWrite(sel);  // bring-up only; no frame is ever sent
  } catch (const std::exception& e) {
    send_text(kTypeError, std::string("bring-up failed: ") + e.what());
    return 9;
  }
  g_channel.store(static_cast<uint8_t>(channel));

  std::thread rx([&] {
    try {
      radio->StartRxLoop(on_packet);
    } catch (const std::exception& e) {
      send_text(kTypeError, std::string("receive loop failed: ") + e.what());
      ::shutdown(g_sock, SHUT_RDWR);
    }
  });

  send_text(kTypeStatus, "ready chip=RTL8822B channel=" + std::to_string(channel));

  // Control loop: runs on this thread, never while holding g_write_mu across device calls.
  uint8_t cmd[4];
  auto last_stats = std::chrono::steady_clock::now();
  while (read_exact(g_sock, cmd, sizeof cmd)) {
    if (cmd[0] == kCmdStop) break;
    if ((cmd[0] == kCmdSetChannel || cmd[0] == kCmdFastHop) && valid_channel(cmd[1])) {
      try {
        if (cmd[0] == kCmdFastHop) {
          radio->FastRetune(cmd[1]);
        } else {
          SelectedChannel c{cmd[1], 0, width_from(cmd[2]), 0};
          radio->SetMonitorChannel(c);
        }
        g_channel.store(cmd[1]);
      } catch (const std::exception& e) {
        send_text(kTypeStatus, std::string("channel error: ") + e.what());
      }
    }
    auto now = std::chrono::steady_clock::now();
    if (now - last_stats > std::chrono::seconds(2)) {
      last_stats = now;
      send_text(kTypeStatus, "stats frames=" + std::to_string(g_frames.load()) +
                                 " dropped=" + std::to_string(g_dropped.load()) + " channel=" + std::to_string(g_channel.load()));
    }
  }

  note("stopping: frames=" + std::to_string(g_frames.load()) + " dropped=" + std::to_string(g_dropped.load()));
  radio->StopRxLoop();
  if (rx.joinable()) rx.join();
  radio.reset();
  usb_lock.reset();
  libusb_release_interface(handle, 0);
  libusb_close(handle);
  libusb_exit(ctx);
  {
    std::lock_guard<std::mutex> lk(g_write_mu);
    ::close(g_sock);
    g_sock = -1;
  }
  return 0;
}
