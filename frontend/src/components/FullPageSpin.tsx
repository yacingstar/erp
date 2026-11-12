import { Flex, Spin } from 'antd'

/** Centered spinner while the first data of a page is loading. */
export function FullPageSpin() {
  return (
    <Flex align="center" justify="center" style={{ minHeight: '60vh' }}>
      <Spin size="large" />
    </Flex>
  )
}
