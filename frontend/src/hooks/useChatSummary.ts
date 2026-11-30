import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { chatSummaryApi } from '@/api/chatSummary'
import { tripKeys } from '@/hooks/useTrips'
import type { ChatSummaryScope } from '@/types/chatSummary'

/** Máy chủ có AI không + chuyến đã bật chưa. Trưởng nhóm có thể đổi → hỏi lại mỗi 60 giây. */
export function useChatAiSettings(tripId: number) {
  return useQuery({
    queryKey: tripKeys.chatAi(tripId),
    queryFn: () => chatSummaryApi.settings(tripId),
    refetchInterval: 60_000,
  })
}

export function useUpdateChatAi(tripId: number) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (enabled: boolean) => chatSummaryApi.update(tripId, { enabled }),
    onMutate: async () => {
      await queryClient.cancelQueries({ queryKey: tripKeys.chatAi(tripId) })
    },
    onSuccess: (result) => queryClient.setQueryData(tripKeys.chatAi(tripId), result),
  })
}

/** Không cache ở FE: server đã cache 60 phút cho cả chuyến. */
export function useChatSummary(tripId: number) {
  return useMutation({
    mutationFn: (scope: ChatSummaryScope) => chatSummaryApi.summarize(tripId, scope),
  })
}
