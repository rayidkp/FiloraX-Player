package com.example.streamplayer

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import androidx.fragment.app.ListFragment

class SamplesFragment : ListFragment() {
    private val samples = listOf(
        StreamEntry(url = "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_ts/master.m3u8",
            title = "Apple BipBop · HLS"),
        StreamEntry(url = "https://storage.googleapis.com/shaka-demo-assets/sintel/dash.mpd",
            title = "Sintel · DASH"),
        StreamEntry(url = "https://storage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
            title = "Big Buck Bunny · MP4"),
    )
    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        listAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, samples.map { it.title })
    }
    override fun onListItemClick(l: ListView, v: View, position: Int, id: Long) {
        (requireActivity() as MainActivity).playFromHome(samples[position])
    }
}
