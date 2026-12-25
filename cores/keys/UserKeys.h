// Emberdeck: the keys of a Wii aren't part of this program. Players can add those of their own
// console, in <Wii root>/keys.txt with lines like "common=<32 hexadecimal digits>".
#pragma once

#include <algorithm>
#include <cctype>
#include <string>
#include <string_view>
#include <vector>

#include "Common/CommonTypes.h"
#include "Common/FileUtil.h"

namespace IOS::HLE
{
// "common", "common-dev", "korean" or "sd". All zeros without a key.
inline std::vector<u8> UserKey(std::string_view name)
{
  std::vector<u8> key(16);
  std::string text;
  if (!File::ReadFileToString(File::GetUserPath(D_WIIROOT_IDX) + "keys.txt", text))
    return key;
  for (size_t at = 0; at < text.size();)
  {
    const size_t end = std::min(text.find('\n', at), text.size());
    const std::string_view line = std::string_view(text).substr(at, end - at);
    at = end + 1;
    if (line.size() < name.size() + 33 || !line.starts_with(name) || line[name.size()] != '=')
      continue;
    const std::string digits(line.substr(name.size() + 1, 32));
    if (!std::ranges::all_of(digits, [](unsigned char c) { return std::isxdigit(c) != 0; }))
      continue;
    for (size_t i = 0; i < key.size(); ++i)
      key[i] = static_cast<u8>(std::stoi(digits.substr(i * 2, 2), nullptr, 16));
    return key;
  }
  return key;
}
}  // namespace IOS::HLE
