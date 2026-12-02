export function vehicleMotionTone(motion) {
  const value = typeof motion === 'string' ? motion.trim() : ''
  if (/未驻车|未停车|未关|未闭|未锁|异常|故障|告警|警告|(?:车门|车窗|天窗|后备箱).*(?:开启|打开|已开)/.test(value)) return 'warning'
  if (/正在充电|充电中|^充电$/.test(value)) return 'charging'
  if (/已驻车|^驻车$|已停车|^停车$|停止行驶|停驶/.test(value)) return 'parked'
  if (/行驶中|正在行驶|驾驶中|移动中|^行驶$|^驾驶$|^移动$/.test(value)) return 'driving'
  return 'unknown'
}

export function vehicleMotionDot(motion, day) {
  const tone = vehicleMotionTone(motion)
  if (tone === 'warning') return day ? '#9f4a13' : '#ffb16a'
  if (tone === 'charging') return day ? '#683bbc' : '#c7a7ff'
  if (tone === 'parked') return day ? '#17648f' : '#53b9f5'
  if (tone === 'driving') return day ? '#176e63' : '#55d8c8'
  return day ? '#667787' : '#8999a6'
}
