<?php

namespace app\api\controller;

use think\Request;

class Tvplay extends Base
{
    public function catalog(Request $request)
    {
        $video = $this->publishedVideo((int)$request->get('vod_id'));
        if (!$video) {
            return json(['code' => 404, 'msg' => '影片不存在']);
        }

        $lines = [];
        foreach ($this->playLines($video) as $sid => $group) {
            $episodes = [];
            foreach ($group['urls'] as $nid => $episode) {
                $episodes[] = ['nid' => $nid, 'name' => $episode['name']];
            }
            if ($episodes) {
                $lines[] = ['sid' => $sid, 'from' => $group['from'], 'urls' => $episodes];
            }
        }
        return json(['code' => 1, 'info' => ['vod_play_list' => $lines]]);
    }

    public function authorize(Request $request)
    {
        if (empty($GLOBALS['user']['user_id'])) {
            return $this->privateReply(['code' => 401, 'msg' => '请先登录']);
        }
        $id = (int)$request->get('id');
        $sid = (int)$request->get('sid');
        $nid = (int)$request->get('nid');
        if ($id < 1 || $sid < 1 || $nid < 1) {
            return $this->privateReply(['code' => 1001, 'msg' => '无效的影片、线路或剧集']);
        }

        $video = $this->publishedVideo($id);
        if (!$video) {
            return $this->privateReply(['code' => 404, 'msg' => '影片不存在']);
        }
        if (!empty($video['vod_copyright']) &&
            in_array((int)($GLOBALS['config']['app']['copyright_status'] ?? 0), [2, 3, 4], true)) {
            return $this->privateReply(['code' => 403, 'msg' => '网站当前限制播放此影片']);
        }
        if ($this->contentPwdLocked($video['vod_pwd'] ?? '', 1, $id) ||
            $this->contentPwdLocked($video['vod_pwd_play'] ?? '', 1, $id, 4)) {
            return $this->privateReply(['code' => 403, 'msg' => '请在网站完成影片密码验证']);
        }

        $lines = $this->playLines($video);
        $episode = $lines[$sid]['urls'][$nid] ?? null;
        if (empty($episode['url'])) {
            return $this->privateReply(['code' => 404, 'msg' => '剧集不存在']);
        }
        $access = $this->check_user_popedom(
            $video['type_id'], 3, ['id' => $id, 'sid' => $sid, 'nid' => $nid], 'play', $video, 0
        );
        if ((int)($access['code'] ?? 0) !== 1) {
            return $this->privateReply($access);
        }
        return $this->privateReply([
            'code' => 1,
            'info' => ['current' => ['nid' => $nid, 'name' => $episode['name'], 'url' => $episode['url']]],
        ]);
    }

    private function publishedVideo($id)
    {
        if ($id < 1) {
            return null;
        }
        $result = model('Vod')->infoData(['vod_id' => $id, 'vod_status' => 1, 'vod_recycle_time' => 0]);
        return (int)($result['code'] ?? 0) === 1 ? $result['info'] : null;
    }

    private function playLines(array $video)
    {
        return mac_play_list(
            $video['vod_play_from'] ?? '',
            $video['vod_play_url'] ?? '',
            $video['vod_play_server'] ?? '',
            $video['vod_play_note'] ?? '',
            'play'
        );
    }

    private function privateReply(array $data)
    {
        return json($data)->header('Cache-Control', 'private, no-store');
    }
}
